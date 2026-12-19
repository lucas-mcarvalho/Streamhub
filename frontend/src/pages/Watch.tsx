import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useCaptions } from '../components/ExternalCaptions'
import { belowAdvertised, dimensions, quality as parseQuality } from '../lib/addons'
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom'
import { AlertTriangle, ArrowLeft, AudioLines, Check, CloudDownload, Flag, Trash2, LayoutGrid, Loader2, Maximize, Minimize, Pause, Play, RotateCcw, RotateCw, Settings, SkipBack, SkipForward, Volume2, VolumeX, X } from 'lucide-react'
import { api, authHeaders, fmtBytes, progressOf, type AudioTrack, type DownloadState, type DubStatus, type GuideEpisode, type LibraryFile, type MediaInfo, type SkipSegment, type SubTrack, type SubtitleApplied, type SubtitleSearch, type VerifyStatus, hasPortugueseSub } from '../api'
import { markPlay } from '../lib/sourceMatch'
import { Notice } from '../components/ui'
import { StabilityBadge } from '../components/StreamCheckView'
import SubtitleFinder from '../components/SubtitleFinder'
import EpisodeGrid, { guideOf } from '../components/EpisodeGrid'
import { parseVtt, subtitleAt, transcodeStart, type Cue } from '../lib/subtitles'
import { attachStream, mseSupported } from '../lib/mseStream'
import { saveProgress, syncProgress } from '../lib/progress'
import { sameEpisode, versionLabel, versionsOf } from '../lib/versions'
import JASSUB from 'jassub'
import { isTV, keepScreenOn, onBack, setKeyInterceptor } from '../lib/tv'

const LANGS: Record<string, string> = {
  por: 'Português', pob: 'Português (Brasil)', eng: 'Inglês', jpn: 'Japonês', spa: 'Espanhol', fre: 'Francês', ger: 'Alemão', ita: 'Italiano',
  ara: 'Árabe', ind: 'Indonésio', tha: 'Tailandês', vie: 'Vietnamita', rus: 'Russo', kor: 'Coreano', chi: 'Chinês', und: 'Indefinido',
}
const langName = (l?: string) => (l ? LANGS[l] ?? l : 'Idioma não marcado')
const audioLabel = (a: AudioTrack) => `${langName(a.language)}${a.title ? ' — ' + a.title : ''} (${a.codec}${a.channels > 2 ? ' ' + a.channels + 'ch' : ''})`
const subLabel = (s: SubTrack) =>
  `${langName(s.language)}${s.language === 'por' && /brazil/i.test(s.title ?? '') ? ' (PT-BR)' : ''}${subTitle(s) ? ' — ' + subTitle(s) : ''}${s.textBased ? '' : ' [imagem, indisponível]'}`
/** Nome da faixa sem o "Brazil · " das legendas externas (o idioma já diz PT-BR). */
const subTitle = (s: SubTrack) => (s.language === 'por' ? (s.title ?? '').replace(/^(Brazil|Portugal) · /, '') : s.title ?? '')

const ctl = 'grid h-9 w-9 shrink-0 sm:h-10 sm:w-10 place-items-center rounded-full text-white transition hover:bg-white/15 active:bg-white/25'

function MenuGroup<K extends number | string>({ items, onPick }: { items: { key: K; label: string; on: boolean; disabled?: boolean }[]; onPick: (k: K) => void }) {
  return (
    <div>
      {items.map((i) => (
        <button key={i.key} disabled={i.disabled} onClick={() => onPick(i.key)}
          className={`flex w-full items-center gap-2 rounded-lg px-3 py-2 text-left transition hover:bg-white/10 disabled:opacity-40 ${i.on ? 'font-semibold text-accent-500' : 'text-zinc-200'}`}>
          <span className="min-w-0 flex-1 break-words">{i.label}</span>{i.on && <Check size={16} className="shrink-0" />}
        </button>
      ))}
    </div>
  )
}

function fmt(t: number) {
  if (!isFinite(t) || t < 0) t = 0
  const h = Math.floor(t / 3600), m = Math.floor((t % 3600) / 60), s = Math.floor(t % 60)
  return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(s).padStart(2, '0')
}

const coarse = () => !isTV && typeof matchMedia === 'function' && matchMedia('(pointer: coarse)').matches

type Storyboard = { url: string; interval: number; cols: number; count: number; w: number; h: number }
const SEGMENT_NAMES: Record<SkipSegment['kind'], string> = { intro: 'Abertura', recap: 'Recapitulação', credits: 'Encerramento', preview: 'Prévia' }

/** Quadro do vídeo e tempo no ponto da barra sob o ponteiro, recortado da grade de miniaturas. */
function SeekPreview({ hover, board, segment }: { hover: { x: number; width: number; t: number }; board?: Storyboard; segment?: SkipSegment['kind'] }) {
  const pw = board ? Math.min(board.w, Math.max(120, hover.width * 0.4)) : 0
  const scale = board ? pw / board.w : 1
  const boxW = board ? pw : 72
  const left = Math.max(0, Math.min(hover.x - boxW / 2, hover.width - boxW))
  const n = board ? Math.min(board.count - 1, Math.max(0, Math.floor(hover.t / board.interval))) : 0
  return (
    <div className="pointer-events-none absolute bottom-full z-20 mb-2 flex flex-col items-center gap-1" style={{ left, width: boxW }}>
      {board && (
        <div className="overflow-hidden rounded-md border border-white/30 bg-black shadow-2xl"
          style={{
            width: pw, height: board.h * scale,
            backgroundImage: `url(${board.url})`,
            backgroundSize: `${board.cols * board.w * scale}px auto`,
            backgroundPosition: `${-(n % board.cols) * board.w * scale}px ${-Math.floor(n / board.cols) * board.h * scale}px`,
          }} />
      )}
      <span className="rounded bg-black/80 px-2 py-0.5 text-center text-xs font-semibold tabular-nums text-white">
        {segment && <span className="mr-1.5 font-normal text-zinc-300">{SEGMENT_NAMES[segment]}</span>}{fmt(hover.t)}
      </span>
    </div>
  )
}

/** Cartão com a capa e o nome do próximo episódio, acima do botão. Sem capa no guia, usa um quadro do próprio arquivo. */
function NextPreview({ file, still, label }: { file: LibraryFile; still?: string; label: string }) {
  const [frame, setFrame] = useState<string>()
  useEffect(() => {
    if (still) return
    let dead = false
    let url: string | undefined
    fetch(`/api/library/${file.id}/thumb?t=300&w=480`, { headers: authHeaders() })
      .then((r) => (r.ok ? r.blob() : Promise.reject()))
      .then((b) => { if (!dead) { url = URL.createObjectURL(b); setFrame(url) } })
      .catch(() => { /* sem miniatura: fica só o nome */ })
    return () => { dead = true; if (url) URL.revokeObjectURL(url) }
  }, [file.id, still])
  const src = still ?? frame
  return (
    <span className="pointer-events-none absolute bottom-full right-0 z-30 mb-2 block w-56 overflow-hidden rounded-lg border border-white/20 bg-zinc-900 text-left text-white shadow-2xl sm:w-64">
      <span className="block aspect-video bg-black">{src && <img src={src} alt="" className="h-full w-full object-cover" />}</span>
      <span className="block px-3 py-2">
        <span className="block text-[11px] font-normal uppercase tracking-wide text-zinc-400">Próximo episódio</span>
        <span className="line-clamp-2 block text-xs font-semibold leading-snug">{label}</span>
      </span>
    </span>
  )
}

/** {@code remote}: fonte de um addon (o vídeo passa pelo servidor, sem arquivo na biblioteca). */
export default function Watch({ remote = false }: { remote?: boolean }) {
  const { id = '' } = useParams()
  // os dois modos têm os mesmos endereços, só muda a base
  const lib = remote ? '/addons/play' : '/library'
  const streamBase = remote ? '/api/addons/stream' : '/api/library/stream'
  const nav = useNavigate()
  const route = useLocation().state
  const advertised = parseQuality(route?.advertised || '')
  const [startup, setStartup] = useState('')
  const [pixels, setPixels] = useState('')
  const [lowRes, setLowRes] = useState(false)
  const measure = (v: HTMLVideoElement) => {
    setPixels(dimensions(v.videoWidth, v.videoHeight, advertised))
    setLowRes(belowAdvertised(v.videoWidth, v.videoHeight, advertised))
  }
  const box = useRef<HTMLDivElement>(null)
  const video = useRef<HTMLVideoElement>(null)
  const pending = useRef<number | null>(null)
  const hideTimer = useRef<number>()
  const playBtn = useRef<HTMLButtonElement>(null)

  const [info, setInfo] = useState<MediaInfo>()
  const [token, setToken] = useState<string>()
  const [err, setErr] = useState<string>()
  const [mode, setMode] = useState<'direct' | 'transcode'>('direct')
  const [offset, setOffset] = useState(0)
  const [cur, setCur] = useState(0)
  const [audio, setAudio] = useState(0)
  const [subIdx, setSubIdx] = useState(-1)
  const [cues, setCues] = useState<Cue[]>([])
  const ext = useCaptions(id, route?.captions, !!info && !!token,
    !info?.subtitles.some(s => s.textBased && /brazil|brasil|pt[-_ ]?br/i.test(s.title || '')),
    () => setSubIdx(-2))
  // legenda .ass original (estilos, falas no topo, placas), desenhada pelo libass no navegador
  const [ass, setAss] = useState<string>()
  // legenda .ass mais recente (enquanto o vídeo baixa ela cresce; o renderizador recriado usa esta)
  const assLatest = useRef<string>()
  const [assFailed, setAssFailed] = useState(false)
  const assRenderer = useRef<JASSUB>()
  const [subtitleDelay, setSubtitleDelay] = useState(0)
  const [subtitleText, setSubtitleText] = useState('')
  const changeSubtitleDelay = (value: number) => {
    const delay = Math.round(Math.max(-120, Math.min(120, value)) * 10) / 10
    setSubtitleDelay(delay)
    try { localStorage.setItem('streamhub.subtitleDelay.' + id, String(delay)) } catch { /* armazenamento indisponível */ }
  }
  const [playing, setPlaying] = useState(false)
  // "Dublado sincronizado" em andamento: o player espera; {@code dubSkip} começa sem a dublagem
  const [dubWait, setDubWait] = useState<DubStatus>()
  // conferência da fonte (é mesmo o título?): o aviso aparece se o servidor concluir que é outro vídeo
  const [verify, setVerify] = useState<VerifyStatus>()
  const [verifyHidden, setVerifyHidden] = useState(false)
  const dubSkip = useRef<() => void>(() => {})
  /** Relê a lista de faixas (depois de baixar ou remover legendas) e escolhe {@code pick}. */
  const reloadInfo = (pick?: number) =>
    api<MediaInfo>(`${lib}/${id}/info`).then((i) => {
      setInfo(i)
      setSubIdx((cur) => (pick != null ? pick : cur === -2 || i.subtitles.some((s) => s.index === cur) ? cur : -1))
    })
  const onSubApplied = (a: SubtitleApplied) => { setSubBanner(false); showSubNote(a.message); reloadInfo(a.index) }
  const applyBestSub = async () => {
    const best = autoSubs?.candidates[0]
    if (!best) return
    setBannerBusy(true)
    try { onSubApplied(await api<SubtitleApplied>(`/library/${id}/subtitles`, { method: 'POST', json: { key: best.key } })) }
    catch (e) { showSubNote((e as Error).message, true) } finally { setBannerBusy(false) }
  }
  const dismissSubBanner = () => {
    setSubBanner(false)
    try { localStorage.setItem('streamhub.subPrompt.off.' + id, '1') } catch { /* armazenamento indisponível */ }
  }
  const [waiting, setWaiting] = useState(true)
  const [volume, setVolume] = useState(1)
  const [muted, setMuted] = useState(false)
  const [rate, setRate] = useState(1)
  const [showUi, setShowUi] = useState(true)
  const [files, setFiles] = useState<LibraryFile[]>([])
  const [menu, setMenu] = useState(false)
  const [reload, setReload] = useState(0)
  const stallSince = useRef<number | null>(null)
  const healthySince = useRef<number | null>(null)
  const retries = useRef(0)
  const [tab, setTab] = useState<'audio' | 'sub' | 'quality' | 'rate' | 'skip'>('sub')
  // vídeo sem legenda em português: busca nos addons de legenda e oferece baixar
  const [autoSubs, setAutoSubs] = useState<SubtitleSearch>()
  const [subBanner, setSubBanner] = useState(false)
  const [bannerBusy, setBannerBusy] = useState(false)
  const [subNote, setSubNote] = useState<{ text: string; err?: boolean }>()
  const noteTimer = useRef<number>()
  const showSubNote = (text: string, isErr = false) => {
    setSubNote({ text, err: isErr })
    window.clearTimeout(noteTimer.current)
    noteTimer.current = window.setTimeout(() => setSubNote(undefined), 9000)
  }
  const [fs, setFs] = useState(false)
  const [fake, setFake] = useState(isTV)
  const [flash, setFlash] = useState<{ side: number; n: number }>()
  const menuOpen = useRef(false)
  const tapTimer = useRef<number>()
  const lastTap = useRef(0)
  const touch = coarse()
  const [volOpen, setVolOpen] = useState(false)
  // iPhone/iPad ignoram o volume definido pela página (só o mudo funciona); lá o controle deslizante não aparece
  const volumeWorks = useMemo(() => {
    try { const v = document.createElement('video'); v.volume = 0.5; return v.volume === 0.5 } catch { return false }
  }, [])
  menuOpen.current = menu || volOpen

  const abs = mode === 'transcode' ? offset + cur : cur
  const duration = info?.duration || video.current?.duration || 0
  const file = files.find((f) => f.id === id)
  // títulos dos episódios (TMDB), carregados uma vez por título; sem eles fica só o número
  const [guide, setGuide] = useState<GuideEpisode[]>([])
  useEffect(() => {
    setGuide([])
    if (!file || file.kind === 'MOVIE') return
    let dead = false
    api<GuideEpisode[]>(`/catalog/episode-guide?title=${encodeURIComponent(file.group)}&kind=${file.kind}`)
      .then((g) => { if (!dead) setGuide(g) }).catch(() => {})
    return () => { dead = true }
  }, [file?.group, file?.kind]) // eslint-disable-line react-hooks/exhaustive-deps
  const guideName = (f?: LibraryFile) => guideOf(guide, f)?.name
  const episodeTitle = guideName(file)
  const episodeLabel = file?.season != null ? `T${file.season} · Episódio ${file.episode}` : file?.episode != null ? `Episódio ${file.episode}` : ''
  // o mesmo episódio em outros arquivos (outras qualidades), para o seletor de qualidade
  const versions = useMemo(() => (file ? versionsOf(files, file) : []), [files, file])
  const quality = file?.quality ?? info?.quality ?? undefined
  // vizinho na lista que seja outro episódio (não outra versão deste), de preferência na mesma qualidade
  const neighbour = (step: 1 | -1) => {
    const i = files.findIndex((f) => f.id === id)
    if (i < 0) return undefined
    for (let j = i + step; files[j]?.group === files[i].group; j += step) {
      if (sameEpisode(files[j], files[i])) continue
      const options = versionsOf(files, files[j])
      return options.find((v) => v.quality === files[i].quality) ?? options[0]
    }
    return undefined
  }
  const next = useMemo(() => neighbour(1), [files, id]) // eslint-disable-line react-hooks/exhaustive-deps
  const prev = useMemo(() => neighbour(-1), [files, id]) // eslint-disable-line react-hooks/exhaustive-deps
  // "Episódio 10 — Nome", para os botões de próximo episódio dizerem o que vem a seguir
  const nextName = guideName(next)
  const nextLabel = !next ? '' : next.episode == null ? next.name
    : `${next.season != null ? `T${next.season} · ` : ''}Episódio ${next.episode}${nextName ? ' — ' + nextName : ''}`

  // Assistido: chegou ao encerramento (ou à prévia do próximo) ou passou de 90% — quase ninguém vê os créditos até o
  // último segundo, e quem pula para o próximo episódio nunca chega ao fim do arquivo.
  const endingStart = useMemo(() => {
    const starts = (info?.skips ?? [])
      .filter((s) => (s.kind === 'credits' || s.kind === 'preview') && (s.kind === 'preview' || duration - s.end < 150) && s.start > duration * 0.5)
      .map((s) => s.start)
    return Math.min(duration * 0.9, ...starts)
  }, [info, duration])
  const persist = () => {
    if (!info || !(duration > 0) || abs <= 0) return
    saveProgress(id, abs >= endingStart ? { pos: 0, dur: duration, done: true } : { pos: abs, dur: duration })
  }
  const persistRef = useRef(persist)
  persistRef.current = persist
  const goTo = (f: LibraryFile) => { persist(); nav('/watch/' + f.id) }
  // troca de qualidade: abre o outro arquivo do mesmo episódio no ponto em que este está
  const changeQuality = (f: LibraryFile) => {
    if (f.id === id) return
    persist()
    if (duration > 0 && abs > 0) saveProgress(f.id, { pos: abs, dur: duration })
    nav('/watch/' + f.id, { replace: true })
  }

  // lista de episódios do título, abaixo do player
  const series = useMemo(() => (file ? files.filter((f) => f.group === file.group && f.kind === file.kind) : []), [files, file?.group, file?.kind]) // eslint-disable-line react-hooks/exhaustive-deps
  const onPickEpisode = useCallback(() => persistRef.current(), [])
  const [progressVersion, setProgressVersion] = useState(0)
  useEffect(() => { window.scrollTo({ top: 0 }) }, [id])
  // miniatura do próximo episódio ao passar o mouse nos botões de próximo
  const [nextHover, setNextHover] = useState<'bar' | 'skip'>()
  useEffect(() => { setNextHover(undefined) }, [id])
  const nextPreview = next && <NextPreview file={next} still={guideOf(guide, next)?.stillUrl} label={nextLabel} />

  // pular abertura/recapitulação/encerramento, a partir dos capítulos do arquivo (ou do AniSkip)
  const [autoSkip, setAutoSkip] = useState(() => { try { return localStorage.getItem('streamhub.autoSkip') === '1' } catch { return false } })
  const changeAutoSkip = (on: boolean) => {
    setAutoSkip(on)
    try { localStorage.setItem('streamhub.autoSkip', on ? '1' : '0') } catch { /* armazenamento indisponível */ }
  }
  const autoSkipped = useRef(new Set<number>())
  useEffect(() => { autoSkipped.current = new Set() }, [id])
  const skip = useMemo(() => {
    const s = info?.skips?.find((x) => abs >= x.start && abs < x.end - 1)
    if (!s) return undefined
    const endsEpisode = s.kind === 'preview' || duration - s.end < 150
    if ((s.kind === 'credits' || s.kind === 'preview') && endsEpisode) {
      return next ? { seg: s, label: 'Próximo episódio', detail: nextLabel, toNext: true, go: () => goTo(next) } : undefined
    }
    const label = s.kind === 'intro' ? 'Pular abertura' : s.kind === 'recap' ? 'Pular recapitulação' : 'Pular encerramento'
    return { seg: s, label, detail: s.mixed ? 'Tem cenas novas do episódio' : '', toNext: false, go: () => seek(s.end) }
  }, [info, abs, duration, next, nextLabel]) // eslint-disable-line react-hooks/exhaustive-deps

  // assistindo enquanto baixa: quanto do vídeo já chegou (atualiza até terminar). Se o vídeo é só para assistir,
  // segue avisando o servidor de vez em quando que o player está aberto: ele só é apagado depois que fechar.
  const [dl, setDl] = useState<DownloadState>()
  useEffect(() => {
    setDl(undefined)
    if (remote) return
    let dead = false
    let timer: number | undefined
    const load = () => api<DownloadState>(`/library/${id}/download`)
      .then((d) => { if (dead) return; setDl(d); if (d.downloading || d.watchOnly) timer = window.setTimeout(load, d.downloading ? 3000 : 60000) })
      .catch(() => { if (!dead) timer = window.setTimeout(load, 10000) })
    load()
    return () => { dead = true; window.clearTimeout(timer) }
  }, [id, remote])
  const downloading = dl?.downloading ?? false
  // prévia da barra de tempo: grade de miniaturas gerada no servidor, pedida só depois que o vídeo começou a tocar
  // (gerar lê o arquivo inteiro e não deve atrasar o início da reprodução)
  const [started, setStarted] = useState(false)
  const [board, setBoard] = useState<Storyboard>()
  const [hover, setHover] = useState<{ x: number; width: number; t: number }>()
  useEffect(() => { setStarted(false); setBoard(undefined); setHover(undefined) }, [id])
  useEffect(() => {
    if (!started || downloading || remote) return // a grade lê o arquivo inteiro: só depois que o download terminar
    let dead = false
    let url: string | undefined
    fetch(`/api/library/${id}/storyboard`, { headers: authHeaders() })
      .then(async (r) => {
        if (!r.ok) throw new Error()
        const meta = Object.fromEntries((r.headers.get('X-Storyboard') ?? '').split(';').map((kv) => kv.split('=')).map(([k, v]) => [k, Number(v)]))
        const blob = await r.blob()
        if (dead || !(meta.interval > 0 && meta.cols > 0 && meta.count > 0 && meta.w > 0 && meta.h > 0)) return
        url = URL.createObjectURL(blob)
        setBoard({ url, interval: meta.interval, cols: meta.cols, count: meta.count, w: meta.w, h: meta.h })
      })
      .catch(() => { /* sem miniaturas: a prévia mostra só o tempo */ })
    return () => { dead = true; if (url) URL.revokeObjectURL(url) }
  }, [started, id, downloading, remote])
  // posição do ponteiro → tempo, com a mesma conta do <input type=range> (o centro do botão vai de 8 px a largura − 8 px)
  const onSeekHover = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.pointerType !== 'mouse' && e.buttons === 0) return // no toque, só enquanto arrasta
    const r = e.currentTarget.getBoundingClientRect()
    const x = Math.max(0, Math.min(e.clientX - r.left, r.width))
    const frac = r.width > 16 ? Math.max(0, Math.min(1, (x - 8) / (r.width - 16))) : 0
    setHover({ x, width: r.width, t: frac * duration })
  }
  useEffect(() => { if (!showUi && playing) setHover(undefined) }, [showUi, playing])

  // carrega informações, token e lista da biblioteca
  useEffect(() => {
    let dead = false
    setSubtitleText('')
    const savedDelay = Number(localStorage.getItem('streamhub.subtitleDelay.' + id))
    setSubtitleDelay(Number.isFinite(savedDelay) ? Math.max(-120, Math.min(120, savedDelay)) : 0)
    setInfo(undefined); setToken(undefined); setErr(undefined); setCues([]); setCur(0); setOffset(0); setAudio(0); setWaiting(true)
    setAutoSubs(undefined); setSubBanner(false); setSubNote(undefined)
    // o progresso vem do servidor antes, para continuar de onde parou mesmo que tenha sido em outro aparelho
    setDubWait(undefined)
    setVerify(undefined); setVerifyHidden(false)
    dubSkip.current = () => {}
    Promise.all([api<MediaInfo>(`${lib}/${id}/info`), api<{ token: string }>(`${lib}/${id}/token`), syncProgress()])
      .then(([first, t]) => {
        if (dead) return
        let begun = false
        // "Dublado sincronizado": o servidor compara os áudios antes de tocar. O player espera (mostrando o andamento),
        // a não ser que a pessoa prefira começar sem a dublagem; aí ela entra no menu de áudio quando ficar pronta.
        if (remote && first.dub?.state === 'SYNCING') {
          setDubWait(first.dub)
          const poll = () => {
            if (dead) return
            api<MediaInfo>(`${lib}/${id}/info`).then((n) => {
              if (dead) return
              if (n.dub?.state === 'SYNCING') { if (!begun) setDubWait(n.dub); window.setTimeout(poll, 1500); return }
              setDubWait(undefined)
              if (!begun) { begin(n); return }
              setInfo((cur) => (cur ? { ...cur, audio: n.audio, dub: n.dub } : cur))
              showSubNote(n.dub?.state === 'READY' ? 'Dublagem pronta: escolha em Configurações → Áudio.' : n.dub?.message ?? 'Não deu para sincronizar a dublagem.', n.dub?.state !== 'READY')
            }).catch(() => { if (!dead) window.setTimeout(poll, 3000) })
          }
          window.setTimeout(poll, 1500)
          dubSkip.current = () => { if (!begun) { setDubWait(undefined); begin(first) } }
          return
        }
        begin(first)

        function watchVerify(v?: VerifyStatus | null) {
          if (dead || !v) return
          if (v.state === 'CHECKING') {
            window.setTimeout(() => {
              api<MediaInfo>(`${lib}/${id}/info`).then((n) => watchVerify(n.verify)).catch(() => window.setTimeout(() => watchVerify(v), 5000))
            }, 3000)
            return
          }
          setVerify(v)
          // a lista de fontes lembra: a errada vai para o fim com o aviso; a conferida ganha o selo
          if (v.state === 'DIFFERENT') markPlay(id!, 'bad')
          else if (v.state === 'SAME') markPlay(id!, 'ok')
        }

        function begin(i: MediaInfo) {
        begun = true
        if (remote) watchVerify(i.verify)
        setProgressVersion((v) => v + 1)
        const saved = progressOf(id).pos
        pending.current = saved > 5 && saved < i.duration - 30 ? saved : null
        const dubbed = i.dub?.state === 'READY' && i.dub.index != null
        setMode(i.directPlay && !dubbed ? 'direct' : 'transcode')
        if ((!i.directPlay || dubbed) && pending.current != null) { setOffset(pending.current); pending.current = null }
        if (dubbed) setAudio(i.dub!.index!)
        else if (i.dub?.state === 'FAILED') showSubNote(i.dub.message, true)
        const pt = i.subtitles.find((s) => s.language === 'por' && s.textBased && /brazil/i.test(s.title ?? ''))
          ?? i.subtitles.find((s) => s.language === 'por' && s.textBased)
        setSubIdx(pt ? pt.index : -1)
        setInfo(i); setToken(t.token)
        // fonte de addon: o player abre sem esperar os addons de legenda; as legendas deles entram na lista quando chegarem
        if (remote && i.subsPending) {
          let tries = 0
          const more = () => {
            if (dead || ++tries > 6) return
            api<MediaInfo>(`${lib}/${id}/info`).then((n) => {
              if (dead) return
              setInfo((cur) => (cur ? { ...cur, subtitles: n.subtitles, subsPending: n.subsPending } : cur))
              // nenhuma legenda escolhida ainda: liga a PT-BR que acabou de chegar
              const br = n.subtitles.find((x) => x.language === 'por' && x.textBased && /brazil/i.test(x.title ?? ''))
              if (br) setSubIdx((cur) => (cur === -1 ? br.index : cur))
              if (n.subsPending) window.setTimeout(more, 2500)
            }).catch(() => { /* segue com as legendas que já tem */ })
          }
          window.setTimeout(more, 2000)
        }
        if (!remote && !hasPortugueseSub(i)) {
          api<SubtitleSearch>(`/library/${id}/subtitles/search`).then((r) => {
            if (dead || r.candidates.length === 0) return
            setAutoSubs(r)
            if (localStorage.getItem('streamhub.subPrompt.off.' + id) !== '1') setSubBanner(true)
          }).catch(() => { /* sem addons de legenda ou título não identificado: fica só o botão no menu */ })
        }
        // arquivo sem abertura nos capítulos: completa com os tempos da comunidade (AniSkip), sem atrasar o início
        if (!remote && !i.skips?.some((s) => s.kind === 'intro')) {
          api<SkipSegment[]>(`/library/${id}/aniskip`).then((found) => {
            if (dead || found.length === 0) return
            setInfo((cur) => {
              if (!cur) return cur
              const have = new Set((cur.skips ?? []).map((s) => s.kind))
              const skips = [...(cur.skips ?? []), ...found.filter((s) => !have.has(s.kind))].sort((a, b) => a.start - b.start)
              return { ...cur, skips }
            })
          }).catch(() => { /* sem AniSkip: segue sem o botão */ })
        }
        }
      })
      .catch((e) => { if (!dead) setErr(e.message) })
    if (!remote) api<LibraryFile[]>('/library?watching=true').then((list) => { if (!dead) setFiles(list) }).catch(() => {})
    return () => { dead = true }
  }, [id, remote]) // eslint-disable-line react-hooks/exhaustive-deps

  // a legenda extraída durante o download vai só até o trecho baixado: recarrega a cada 10% e ao terminar
  const [subRev, setSubRev] = useState(0)
  const subAt = useRef<number | null>(null)
  useEffect(() => { subAt.current = null }, [id])
  useEffect(() => {
    if (!dl) return
    const frac = dl.downloading && dl.size > 0 ? dl.buffered / dl.size : 1
    if (subAt.current == null) { subAt.current = frac; return }
    if (frac >= 1 ? subAt.current < 1 : frac - subAt.current >= 0.1) { subAt.current = frac; setSubRev((v) => v + 1) }
  }, [dl])

  // legenda selecionada: .ass vai para o libass; as demais (ou se o libass falhar) viram texto simples
  const subCodec = info?.subtitles.find((s) => s.index === subIdx)?.codec
  const useAss = (subCodec === 'ass' || subCodec === 'ssa') && !assFailed
  useEffect(() => {
    setCues(subIdx === -2 ? ext.files : []); setAss(undefined)
    if (subIdx < 0 || !token) return
    let dead = false
    if (useAss) {
      fetch(`${streamBase}/${id}/subtitle/${subIdx}/ass?token=${encodeURIComponent(token)}`)
        .then((r) => (r.ok ? r.text() : Promise.reject()))
        .then((t) => { if (!dead) { assLatest.current = t; setAss(t) } })
        .catch(() => { if (!dead) setAssFailed(true) })
      return () => { dead = true }
    }
    fetch(`${streamBase}/${id}/subtitle/${subIdx}?token=${encodeURIComponent(token)}`)
      .then((r) => (r.ok ? r.text() : Promise.reject()))
      .then((t) => { if (!dead) setCues(parseVtt(t)) })
      .catch(() => { if (!dead) setErr('Não foi possível carregar a legenda selecionada.') })
    return () => { dead = true }
  }, [subIdx, token, id, useAss, ext.files])

  useEffect(() => { setAssFailed(false) }, [id])

  // recarrega a legenda com o que baixou desde a última vez, sem apagar a que está na tela
  useEffect(() => {
    if (subRev === 0 || subIdx < 0 || !token) return
    let dead = false
    const base = `${streamBase}/${id}/subtitle/${subIdx}`
    fetch(`${base}${useAss ? '/ass' : ''}?token=${encodeURIComponent(token)}`)
      .then((r) => (r.ok ? r.text() : Promise.reject()))
      .then((t) => {
        if (dead) return
        if (!useAss) { setCues(parseVtt(t)); return }
        assLatest.current = t
        const r = assRenderer.current
        if (r) r.setTrack(t)
        else setAss(t)
      })
      .catch(() => { /* fica com a legenda anterior */ })
    return () => { dead = true }
  }, [subRev, subIdx]) // eslint-disable-line react-hooks/exhaustive-deps


  const src = token
    ? mode === 'direct'
      ? `${streamBase}/${id}?token=${encodeURIComponent(token)}&r=${reload}`
      : `${streamBase}/${id}/transcode?token=${encodeURIComponent(token)}&start=${transcodeStart(offset)}&audio=${audio}&r=${reload}`
    : undefined

  // Vídeo convertido: a página lê o fluxo e alimenta o player (MediaSource). Deixar o navegador baixar por conta própria
  // travava: com o buffer cheio ele fechava a conexão e pedia a continuação, que uma conversão ao vivo não tem como dar.
  const [mseFailed, setMseFailed] = useState(false)
  useEffect(() => { setMseFailed(false) }, [id])
  const useMse = mode === 'transcode' && !mseFailed && mseSupported()
  useEffect(() => {
    const v = video.current
    if (!v || !src || !useMse) return
    return attachStream(v, src, () => setMseFailed(true))
  }, [src, useMse])

  // O <video> é recriado a cada troca de src (key), então o renderizador acompanha.
  useEffect(() => {
    const v = video.current
    if (!ass || !v || !token) return
    let r: JASSUB
    try {
      r = new JASSUB({
        video: v,
        subContent: assLatest.current ?? ass,
        workerUrl: '/jassub/jassub-worker.js',
        wasmUrl: '/jassub/jassub-worker.wasm',
        modernWasmUrl: '/jassub/jassub-worker-modern.wasm',
        legacyWasmUrl: '/jassub/jassub-worker.wasm.js',
        availableFonts: { 'liberation sans': '/jassub/default.woff2' },
        fallbackFont: 'liberation sans',
        fonts: Array.from({ length: info?.fonts ?? 0 }, (_, n) => `${streamBase}/${id}/font/${n}?token=${encodeURIComponent(token)}`),
        useLocalFonts: false,
      })
    } catch {
      setAssFailed(true)
      return
    }
    const onError = () => setAssFailed(true)
    r.addEventListener('error', onError)
    assRenderer.current = r
    return () => {
      r.removeEventListener('error', onError)
      const parent = (r as unknown as { _canvasParent?: HTMLElement })._canvasParent
      r.destroy()
      parent?.remove() // o <video> antigo já saiu do DOM, então o destroy não acha o pai
      if (assRenderer.current === r) assRenderer.current = undefined
    }
  }, [ass, src, useMse, token, id, info?.fonts])

  // tempo da legenda = tempo do vídeo + início da conversão − atraso escolhido
  useEffect(() => {
    const r = assRenderer.current
    if (r) (r as unknown as { timeOffset: number }).timeOffset = (mode === 'transcode' ? Number(transcodeStart(offset)) : 0) - subtitleDelay
  })

  // Read the actual media clock on each animation frame, including pauses, seeks and speed changes.
  useEffect(() => {
    let frame = 0
    const update = () => {
      const v = video.current
      const time = v ? v.currentTime + (mode === 'transcode' ? Number(transcodeStart(offset)) : 0) : 0
      setSubtitleText(v && v.readyState >= 2 ? subtitleAt(cues, time, subtitleDelay) : '')
      frame = window.requestAnimationFrame(update)
    }
    update()
    return () => window.cancelAnimationFrame(frame)
  }, [cues, subtitleDelay, mode, offset, src])

  // salva posição
  // (o intervalo não pode depender da posição: ela muda várias vezes por segundo e ele nunca chegaria a disparar)
  useEffect(() => {
    if (!playing) return
    const t = setInterval(() => persistRef.current(), 5000)
    return () => clearInterval(t)
  }, [playing, id])

  // travou (sem dados por vários segundos) ou o fluxo acabou antes da hora: reabre o vídeo na posição atual,
  // o mesmo que voltar 10 s à mão
  const recover = () => {
    if (retries.current >= 5) {
      setErr(remote ? 'A fonte travou várias vezes seguidas: ela parece instável. Volte ao título e escolha outra fonte.'
        : 'A reprodução travou várias vezes seguidas. Verifique a conexão com o servidor e tente de novo.')
      return
    }
    retries.current++
    if (mode === 'transcode') { setOffset(abs); setCur(0) } else pending.current = abs
    setWaiting(true)
    setReload((r) => r + 1)
  }
  const recoverRef = useRef(recover)
  recoverRef.current = recover

  const lastTime = useRef<{ v?: HTMLVideoElement; t: number }>({ t: -1 })
  useEffect(() => {
    const iv = window.setInterval(() => {
      const v = video.current
      if (!v || v.paused || v.ended || v.seeking) { stallSince.current = null; healthySince.current = null; lastTime.current = { t: -1 }; return }
      const now = Date.now()
      // imagem congelada: o navegador diz que tem dados, mas o relógio do vídeo não anda
      const frozen = lastTime.current.v === v && lastTime.current.t === v.currentTime
      lastTime.current = { v, t: v.currentTime }
      if (v.readyState < 3 || frozen) {
        healthySince.current = null
        stallSince.current ??= now
        if (now - stallSince.current > 8000) { stallSince.current = null; recoverRef.current() }
      } else {
        stallSince.current = null
        healthySince.current ??= now
        if (now - healthySince.current > 20000) retries.current = 0
      }
    }, 1000)
    return () => window.clearInterval(iv)
  }, [])

  const seek = useCallback((t: number) => {
    const target = Math.max(0, Math.min(t, (info?.duration ?? t) - 1))
    if (mode === 'direct') { if (video.current) video.current.currentTime = target }
    else { setOffset(target); setCur(0); setWaiting(true) }
  }, [mode, info])

  // arrastando a barra na conversão: cada posição abriria uma conversão nova no servidor; só pula ao parar de arrastar
  const [scrub, setScrub] = useState<number>()
  const scrubTimer = useRef<number>(undefined)
  const seekBar = (t: number) => {
    if (mode !== 'transcode') { seek(t); return }
    setScrub(t)
    window.clearTimeout(scrubTimer.current)
    scrubTimer.current = window.setTimeout(() => { setScrub(undefined); seek(t) }, 350)
  }

  // pulo automático: só abertura e recapitulação, uma vez por trecho (voltar até ele de propósito não pula de novo)
  useEffect(() => {
    // abertura com cenas novas por cima: só pula se a pessoa clicar
    if (!autoSkip || !skip || waiting || skip.seg.mixed || (skip.seg.kind !== 'intro' && skip.seg.kind !== 'recap')) return
    if (autoSkipped.current.has(skip.seg.start)) return
    autoSkipped.current.add(skip.seg.start)
    skip.go()
  }, [autoSkip, skip, waiting])

  const toggle = useCallback(() => {
    const v = video.current
    if (v) v.paused ? v.play() : v.pause()
  }, [])

  const changeAudio = (i: number) => {
    if (i === audio) return
    const t = abs
    setAudio(i)
    if (i === 0 && info?.directPlay) { pending.current = t; setMode('direct'); setOffset(0) }
    else { setMode('transcode'); setOffset(t); setCur(0) }
    setWaiting(true)
  }

  // tela cheia real quando existe; senão (iPhone) o player ocupa a tela por CSS
  const fullscreen = useCallback(() => {
    const el = box.current
    if (!el) return
    if (document.fullscreenElement) { document.exitFullscreen(); return }
    if (fake) { setFake(false); return }
    if (el.requestFullscreen) el.requestFullscreen().catch(() => setFake(true))
    else setFake(true)
  }, [fake])

  useEffect(() => {
    const h = () => {
      const on = document.fullscreenElement === box.current
      setFs(on)
      try {
        const o = screen.orientation as ScreenOrientation & { lock?: (o: string) => Promise<void> }
        if (on && coarse()) o.lock?.('landscape').catch(() => {}); else if (!on) o.unlock?.()
      } catch { /* orientação não suportada */ }
    }
    document.addEventListener('fullscreenchange', h)
    return () => document.removeEventListener('fullscreenchange', h)
  }, [])
  useEffect(() => {
    if (!fake) return
    document.body.style.overflow = 'hidden'
    return () => { document.body.style.overflow = '' }
  }, [fake])

  // atalhos de teclado
  useEffect(() => {
    if (isTV) return
    const h = (e: KeyboardEvent) => {
      if ((e.target as HTMLElement)?.tagName === 'SELECT' || (e.target as HTMLElement)?.tagName === 'INPUT') return
      if (e.key === ' ' || e.key === 'k') { e.preventDefault(); toggle() }
      else if (e.key === 'ArrowRight') seek(abs + 10)
      else if (e.key === 'ArrowLeft') seek(abs - 10)
      else if (e.key === 'f') fullscreen()
      else if (e.key === 'm') setMuted((m) => !m)
      else if (e.key === 's' && skip) skip.go()
      else if (e.key === 'Escape' && fake) setFake(false)
    }
    window.addEventListener('keydown', h)
    return () => window.removeEventListener('keydown', h)
  }, [toggle, seek, fullscreen, abs, fake, skip])

  useEffect(() => { if (video.current) { video.current.volume = volume; video.current.muted = muted } }, [volume, muted, src, useMse])
  useEffect(() => { if (video.current) video.current.playbackRate = rate }, [rate, src, useMse])

  const poke = () => {
    setShowUi(true)
    window.clearTimeout(hideTimer.current)
    hideTimer.current = window.setTimeout(() => { if (!menuOpen.current) setShowUi(false) }, 3000)
  }

  // Controle remoto (modo TV). Controles escondidos: ←/→ pulam 10 s, OK pausa, ↑/↓ mostram os controles.
  // Controles visíveis: as setas andam entre os botões (navegação da TV) e cada tecla segura os controles na tela.
  const tvKeys = useRef<(e: KeyboardEvent) => boolean>(() => false)
  tvKeys.current = (e) => {
    const k = e.key
    if (k === 'MediaPlayPause' || k === 'MediaPlay' || k === 'MediaPause') {
      const v = video.current
      if (v) { if (k === 'MediaPlay') v.play(); else if (k === 'MediaPause') v.pause(); else toggle() }
      poke(); return true
    }
    if (k === 'MediaFastForward') { seek(abs + 30); poke(); return true }
    if (k === 'MediaRewind') { seek(abs - 30); poke(); return true }
    if (k === 'MediaTrackNext' && next) { goTo(next); return true }
    if (k === 'MediaTrackPrevious' && prev) { goTo(prev); return true }
    if (menu || volOpen) { poke(); return false }
    const hidden = playing && !showUi
    const arrow = k === 'ArrowLeft' || k === 'ArrowRight' || k === 'ArrowUp' || k === 'ArrowDown'
    if (hidden) {
      if (k === 'ArrowLeft' || k === 'ArrowRight') {
        const side = k === 'ArrowLeft' ? -1 : 1
        const now = Date.now()
        seek(abs + side * 10); setFlash({ side, n: now })
        window.setTimeout(() => setFlash((f) => (f?.n === now ? undefined : f)), 600)
        return true
      }
      if (k === 'Enter' || k === ' ') { toggle(); poke(); return true }
      if (arrow) {
        poke()
        if (skip) (document.querySelector('[data-skip-btn]') as HTMLElement | null)?.focus()
        else playBtn.current?.focus()
        return true
      }
      return false
    }
    // barra de tempo focada: ←/→ andam 10 s (o padrão do controle deslizante seria 1 s)
    const a = document.activeElement as HTMLInputElement | null
    if (a?.classList.contains('seek') && (k === 'ArrowLeft' || k === 'ArrowRight')) { seek(abs + (k === 'ArrowLeft' ? -10 : 10)); poke(); return true }
    // nada focado dentro do player: OK pausa/continua
    if ((k === 'Enter' || k === ' ') && (!a || a === document.body || a.tagName === 'VIDEO')) { toggle(); poke(); return true }
    if (arrow && (!a || a === document.body || !box.current?.contains(a))) { poke(); playBtn.current?.focus(); return true }
    poke()
    return false
  }
  useEffect(() => {
    if (!isTV) return
    setKeyInterceptor((e) => tvKeys.current(e))
    // voltar: fecha o menu; depois esconde os controles; depois sai do player
    const off = onBack(() => {
      if (menu || volOpen) { setMenu(false); setVolOpen(false); playBtn.current?.focus(); return true }
      if (playing && showUi) { window.clearTimeout(hideTimer.current); setShowUi(false); (document.activeElement as HTMLElement | null)?.blur(); return true }
      return false
    })
    return () => { setKeyInterceptor(null); off() }
  }, [menu, volOpen, playing, showUi])
  // tela da TV não apaga enquanto o vídeo toca
  useEffect(() => { if (isTV) keepScreenOn(playing) }, [playing])
  useEffect(() => () => keepScreenOn(false), [])
  // ao abrir o menu de configurações, o foco vai para a primeira opção
  useEffect(() => {
    if (!isTV || !menu) return
    const t = window.setTimeout(() => (document.querySelector('[data-tv-scope].player-menu button') as HTMLElement | null)?.focus(), 50)
    return () => window.clearTimeout(t)
  }, [menu])

  // ao trocar de episódio, os controles (com o nome do episódio no topo) aparecem por alguns segundos
  useEffect(() => { poke() }, [id]) // eslint-disable-line react-hooks/exhaustive-deps

  // toque: 1 toque mostra/esconde os controles, 2 toques nas laterais pulam 10 s, 2 toques no centro pausam
  const onTap = (e: React.MouseEvent<HTMLElement>) => {
    if (menu) { setMenu(false); return }
    if (volOpen) { setVolOpen(false); return }
    if (!touch) { toggle(); return }
    const r = e.currentTarget.getBoundingClientRect()
    const x = (e.clientX - r.left) / r.width
    const now = Date.now()
    if (now - lastTap.current < 300) {
      window.clearTimeout(tapTimer.current)
      lastTap.current = 0
      if (x < 0.35) { seek(abs - 10); setFlash({ side: -1, n: now }) }
      else if (x > 0.65) { seek(abs + 10); setFlash({ side: 1, n: now }) }
      else toggle()
      window.setTimeout(() => setFlash((f) => (f?.n === now ? undefined : f)), 600)
      return
    }
    lastTap.current = now
    tapTimer.current = window.setTimeout(() => {
      if (showUi && playing) { window.clearTimeout(hideTimer.current); setShowUi(false) } else poke()
    }, 300)
  }

  const uiVisible = showUi || !playing
  const expanded = fs || fake
  const tabs = [
    ...(info && info.audio.length > 1 ? [{ id: 'audio' as const, label: 'Áudio' }] : []),
    { id: 'sub' as const, label: 'Legenda' },
    ...(versions.length > 1 ? [{ id: 'quality' as const, label: 'Qualidade' }] : []),
    { id: 'rate' as const, label: 'Velocidade' },
    ...(info?.skips?.some((s) => s.kind === 'intro' || s.kind === 'recap') ? [{ id: 'skip' as const, label: 'Abertura' }] : []),
  ]
  const activeTab = tabs.some((t) => t.id === tab) ? tab : tabs[0].id

  if (err && !info) return <Notice text={err} />
  return (
    <div>
      {verify?.state === 'DIFFERENT' && !verifyHidden && (
        <div role="alert" className="mb-3 flex flex-wrap items-center gap-3 rounded-xl border border-red-500/40 bg-red-950/40 p-3 text-sm text-red-100">
          <AlertTriangle size={18} className="shrink-0 text-red-300" />
          <span className="min-w-0 flex-1"><b>Esta fonte parece ser outro vídeo.</b> {verify.message}</span>
          {info?.back && <Link to={info.back} className="rounded-lg bg-red-500/80 px-3 py-1.5 text-xs font-bold text-white hover:bg-red-500">Escolher outra fonte</Link>}
          <button onClick={() => { markPlay(id!, 'ok'); setVerifyHidden(true) }} className="rounded-lg px-3 py-1.5 text-xs font-semibold text-red-200 hover:bg-white/10">É o vídeo certo</button>
          <button onClick={() => setVerifyHidden(true)} className="rounded-lg px-3 py-1.5 text-xs font-semibold text-red-200 hover:bg-white/10">Continuar assistindo</button>
        </div>
      )}
      <div className="mb-2 flex items-center justify-between text-sm">
        <span className="flex items-center gap-3">
          <Link to={remote ? info?.back ?? '/addons' : '/library'} className="flex items-center gap-1 text-zinc-400 hover:text-white"><ArrowLeft size={16} />{remote ? 'Voltar ao título' : 'Biblioteca'}</Link>
          {remote && info?.back && (
            <button onClick={() => { markPlay(id!, 'bad'); nav(info.back!) }} title="É outro filme ou episódio: a fonte vai para o fim da lista, com o aviso"
              className="flex items-center gap-1 text-xs text-zinc-500 hover:text-red-300"><Flag size={13} />Fonte errada</button>
          )}
        </span>
        <span className="line-clamp-2 pl-4 text-right text-zinc-300 sm:truncate">{remote && <>{info?.title}{info?.subtitle && <span className="text-zinc-400"> · {info.subtitle}</span>}{info?.check && <StabilityBadge check={info.check} />}</>}{file?.group}{episodeLabel && ` · ${episodeLabel}`}{episodeTitle && <span className="text-zinc-400"> — {episodeTitle}</span>}{quality && <span title="Qualidade do vídeo" className="ml-2 rounded border border-line px-1.5 py-px align-middle text-[11px] font-bold text-zinc-300">{quality}</span>}{dl?.downloading && (
          <span title="Tocando enquanto o torrent baixa. Pular para um trecho que ainda não chegou espera o download chegar lá."
            className="ml-2 inline-flex items-center gap-1 rounded border border-sky-400/40 bg-sky-500/10 px-1.5 py-px align-middle text-[11px] font-bold text-sky-300">
            <CloudDownload size={12} />Baixando · {Math.floor((dl.buffered / Math.max(1, dl.size)) * 100)}% ({fmtBytes(dl.buffered)} de {fmtBytes(dl.size)})
          </span>)}{dl?.watchOnly && (
          <span title="Este vídeo não fica salvo: é apagado alguns minutos depois que você sair do player"
            className="ml-2 inline-flex items-center gap-1 rounded border border-line px-1.5 py-px align-middle text-[11px] font-bold text-zinc-400">
            <Trash2 size={12} />Apagado ao sair
          </span>)}</span>
      </div>
      {pixels && <p className={`mb-2 text-xs ${lowRes ? 'font-semibold text-amber-300' : 'text-zinc-400'}`}
        title={lowRes ? 'A fonte anunciou uma resolução maior que a do vídeo real' : undefined}>{lowRes ? '⚠ ' : ''}{pixels}{startup}</p>}
      <div ref={box} data-tv-scope={isTV ? '' : undefined} onPointerMove={(e) => { if (e.pointerType === 'mouse') poke() }} onMouseLeave={() => !touch && playing && !menu && setShowUi(false)}
        className={`overflow-hidden bg-black ${fake ? 'fixed inset-0 z-[100] h-[100dvh] w-screen' : fs ? 'h-full w-full' : 'relative mx-auto aspect-video max-h-[calc(100dvh-5.5rem)] w-full rounded-lg'} ${uiVisible ? '' : 'cursor-none'}`}>
        {src && (
          <video key={src + (useMse ? '|mse' : '')} ref={video} src={useMse ? undefined : src} autoPlay playsInline className="h-full w-full" onClick={onTap} onDoubleClick={() => { if (!touch) fullscreen() }}
            onPlay={() => setPlaying(true)} onPause={() => { setPlaying(false); persist() }}
            onWaiting={() => setWaiting(true)} onPlaying={() => { setWaiting(false); setStarted(true)
              const elapsed = Date.now() - route?.startedAt
              if (elapsed > 0 && elapsed < 600000) setStartup(prev => prev || ' · Preparação até reprodução em ' + (elapsed / 1000).toFixed(1) + ' s') }} onCanPlay={() => setWaiting(false)}
            onTimeUpdate={(e) => setCur(e.currentTarget.currentTime)}
            onResize={e => measure(e.currentTarget)}
            onLoadedMetadata={(e) => {
              measure(e.currentTarget)
              if (pending.current != null && mode === 'direct') { e.currentTarget.currentTime = pending.current; pending.current = null }
            }}
            onEnded={() => {
              if (mode === 'transcode' && duration > 0 && abs < duration - 10 && retries.current < 5) { recover(); return } // fluxo cortado antes do fim
              saveProgress(id, { pos: 0, dur: duration, done: true }); if (next) nav('/watch/' + next.id) }}
            onError={() => {
              if (mode === 'direct') { setErr(undefined); setOffset(abs); setCur(0); setMode('transcode') }
              else if (abs > 0 && retries.current < 5) recover()
              else setErr('Não foi possível reproduzir este arquivo.')
            }} />
        )}
        {waiting && !err && !dubWait && <div className="pointer-events-none absolute inset-0 grid place-items-center"><Loader2 size={40} className="animate-spin text-white/80" /></div>}
        {dubWait && (
          <div className="absolute inset-0 z-20 grid place-items-center bg-black/80 p-4 text-center">
            <div className="w-full max-w-sm">
              <AudioLines size={34} className="mx-auto mb-3 text-sky-300" />
              <p className="font-semibold">Sincronizando a dublagem</p>
              <p className="mt-1 text-xs text-zinc-300">{dubWait.message}</p>
              <div className="mx-auto mt-4 h-1.5 w-full overflow-hidden rounded bg-white/10">
                <div className="h-full bg-sky-400 transition-[width] duration-700" style={{ width: `${Math.max(4, (dubWait.done / Math.max(1, dubWait.total)) * 100)}%` }} />
              </div>
              <p className="mt-2 text-[11px] text-zinc-400">Comparando trechos dos dois áudios ({dubWait.done} de {dubWait.total}). Leva cerca de 20 a 40 s.</p>
              <button onClick={() => dubSkip.current()} className="mt-4 rounded-lg bg-white/10 px-3 py-1.5 text-xs font-semibold hover:bg-white/20">
                Assistir sem esperar (a dublagem entra no menu de áudio quando ficar pronta)
              </button>
            </div>
          </div>
        )}
        {flash && (
          <div className={`pointer-events-none absolute top-1/2 grid h-24 w-24 -translate-y-1/2 place-items-center rounded-full bg-white/20 text-sm font-bold backdrop-blur ${flash.side < 0 ? 'left-[8%]' : 'right-[8%]'}`}>
            {flash.side < 0 ? <RotateCcw size={26} /> : <RotateCw size={26} />}<span className="-mt-3 text-xs">10 s</span>
          </div>
        )}
        {touch && !playing && !waiting && !err && uiVisible && (
          <button onClick={toggle} aria-label="Reproduzir" className="absolute left-1/2 top-1/2 grid h-16 w-16 -translate-x-1/2 -translate-y-1/2 place-items-center rounded-full bg-accent-600/90 shadow-xl backdrop-blur active:scale-95">
            <Play size={30} fill="white" className="ml-1" />
          </button>
        )}
        {subtitleText && (
          <div className={`pointer-events-none absolute inset-x-0 flex justify-center px-3 text-center transition-all sm:px-6 ${uiVisible ? 'bottom-24 sm:bottom-24' : 'bottom-6 sm:bottom-8'}`}>
            <span className="anime-sub whitespace-pre-line">{subtitleText}</span>
          </div>
        )}
        {skip && !menu && !volOpen && (
          <button data-skip-btn onClick={skip.go} title={skip.toNext ? undefined : `${skip.label} (s)`}
            onMouseEnter={() => { if (skip.toNext) setNextHover('skip') }} onMouseLeave={() => setNextHover(undefined)}
            className={`absolute right-3 z-10 flex items-center gap-1.5 rounded-md border border-white/40 bg-black/70 px-3 py-1.5 text-xs font-semibold text-white shadow-xl backdrop-blur transition-all hover:bg-white hover:text-black active:scale-95 sm:right-6 sm:gap-2 sm:px-5 sm:py-2.5 sm:text-base ${uiVisible ? 'bottom-[5.5rem] sm:bottom-24' : 'bottom-4 sm:bottom-8'}`}>
            <span className="min-w-0 text-left">
              <span className="block">{skip.label}</span>
              {skip.detail && <span className="block max-w-[11rem] truncate text-[11px] font-normal opacity-80 sm:max-w-xs sm:text-xs">{skip.detail}</span>}
            </span>
            <SkipForward size={16} className="shrink-0" />
            {nextHover === 'skip' && skip.toNext && nextPreview}
          </button>
        )}
        {subBanner && autoSubs && !menu && (
          <div className="absolute right-3 top-3 z-10 w-72 max-w-[calc(100%-1.5rem)] rounded-xl border border-white/15 bg-zinc-900/90 p-3 text-sm shadow-2xl backdrop-blur">
            <div className="flex items-start gap-2">
              <div className="min-w-0 flex-1">
                <p className="font-semibold">Sem legenda em português neste vídeo</p>
                <p className="mt-0.5 text-xs text-zinc-300">Encontramos {autoSubs.candidates.length} {autoSubs.candidates.length === 1 ? 'legenda' : 'legendas'} em português nos addons de legenda.</p>
              </div>
              <button onClick={dismissSubBanner} aria-label="Não mostrar de novo para este vídeo" title="Não mostrar de novo para este vídeo" className="rounded p-0.5 text-zinc-400 hover:bg-white/10 hover:text-white"><X size={16} /></button>
            </div>
            <div className="mt-2.5 flex gap-2">
              <button onClick={applyBestSub} disabled={bannerBusy} className="flex flex-1 items-center justify-center gap-1.5 rounded-lg bg-accent-600 px-2 py-1.5 text-xs font-semibold hover:bg-accent-500 disabled:opacity-60">
                {bannerBusy && <Loader2 size={14} className="animate-spin" />}{bannerBusy ? 'Sincronizando…' : 'Usar a melhor'}
              </button>
              <button onClick={() => { setSubBanner(false); setTab('sub'); setMenu(true) }} className="flex-1 rounded-lg bg-white/10 px-2 py-1.5 text-xs font-semibold hover:bg-white/20">Ver opções</button>
            </div>
          </div>
        )}
        {subNote && !menu && (
          <div className={`pointer-events-none absolute right-3 top-3 z-10 w-72 max-w-[calc(100%-1.5rem)] rounded-xl border px-3 py-2 text-xs shadow-2xl backdrop-blur ${subNote.err ? 'border-red-400/30 bg-red-950/85 text-red-200' : 'border-emerald-400/30 bg-emerald-950/85 text-emerald-100'}`}>
            {subNote.text}
          </div>
        )}
        {remote && info?.title && (
          <div className={`pointer-events-none absolute inset-x-0 top-0 bg-gradient-to-b from-black/80 to-transparent px-4 pb-10 pt-3 transition-opacity sm:block sm:px-6 ${expanded ? '' : 'hidden'} ${uiVisible ? 'opacity-100' : 'opacity-0'}`} style={{ paddingTop: 'max(0.75rem, env(safe-area-inset-top))' }}>
            <div className="truncate text-xs font-medium text-zinc-300 sm:text-sm">{info.title}{quality && ` · ${quality}`}</div>
            {info.subtitle && <div className="truncate text-base font-semibold text-white [text-shadow:0_1px_3px_#000] sm:text-xl">{info.subtitle}</div>}
          </div>
        )}
        {file && (
          <div className={`pointer-events-none absolute inset-x-0 top-0 bg-gradient-to-b from-black/80 to-transparent px-4 pb-10 pt-3 transition-opacity sm:block sm:px-6 ${expanded ? '' : 'hidden'} ${uiVisible ? 'opacity-100' : 'opacity-0'}`} style={{ paddingTop: 'max(0.75rem, env(safe-area-inset-top))' }}>
            <div className="truncate text-xs font-medium text-zinc-300 sm:text-sm">{file.group}{quality && ` · ${quality}`}</div>
            <div className="truncate text-base font-semibold text-white [text-shadow:0_1px_3px_#000] sm:text-xl">
              {episodeLabel ? <><span className="text-accent-400">{episodeLabel}</span>{episodeTitle && ` — ${episodeTitle}`}</> : file.name}
            </div>
          </div>
        )}
        {menu && info && (
          <div data-tv-scope className="player-menu absolute bottom-24 right-2 top-2 z-10 flex w-72 max-w-[calc(100%-1rem)] flex-col rounded-xl border border-white/10 bg-zinc-900/95 p-1.5 text-sm shadow-2xl backdrop-blur">
            <div className="mb-1 flex shrink-0 flex-wrap gap-1">
              {tabs.map((t) => (
                <button key={t.id} onClick={() => setTab(t.id)} className={`flex-1 rounded-lg px-2 py-1.5 text-xs font-semibold transition ${activeTab === t.id ? 'bg-accent-600 text-white' : 'text-zinc-300 hover:bg-white/10'}`}>{t.label}</button>
              ))}
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto">
              {activeTab === 'audio' && <MenuGroup items={info.audio.map((a) => ({ key: a.index, label: audioLabel(a), on: a.index === audio }))} onPick={(k) => { changeAudio(Number(k)); setMenu(false) }} />}
              {activeTab === 'sub' && <>
                <MenuGroup items={[{ key: -1, label: 'Sem legenda', on: subIdx === -1 }, ...(ext.files.length ? [{ key: -2, label: 'Legenda externa', on: subIdx === -2 }] : []), ...info.subtitles.map((x) => ({ key: x.index, label: subLabel(x), on: x.index === subIdx, disabled: !x.textBased }))]} onPick={(k) => { ext.manual(); setSubIdx(Number(k)) }} />
                {ext.panel}
                {subIdx !== -1 && <div className="mt-2 space-y-2 border-t border-white/10 px-3 py-3">
                  <div className="flex items-center justify-between gap-2">
                    <span>Sincronização</span>
                    <output className="tabular-nums" aria-live="polite">{subtitleDelay > 0 ? '+' : ''}{subtitleDelay.toFixed(1)} s</output>
                  </div>
                  <div className="flex gap-2">
                    <button className="flex-1 rounded-lg bg-white/10 px-2 py-2 hover:bg-white/20" aria-label="Adiantar legenda em 0,5 segundo" onClick={() => changeSubtitleDelay(subtitleDelay - 0.5)}>Adiantar 0,5 s</button>
                    <button className="flex-1 rounded-lg bg-white/10 px-2 py-2 hover:bg-white/20" aria-label="Atrasar legenda em 0,5 segundo" onClick={() => changeSubtitleDelay(subtitleDelay + 0.5)}>Atrasar 0,5 s</button>
                  </div>
                  <button className="text-xs text-accent-400 hover:underline" onClick={() => changeSubtitleDelay(0)}>Restaurar sincronização</button>
                  <p className="text-xs text-zinc-400">Se a fala antiga continua na tela, use Adiantar. Ajuste salvo para este episódio.</p>
                </div>}
                {!remote && <SubtitleFinder key={id + (autoSubs ? ':auto' : '')} fileId={id} initial={autoSubs}
                  hasDownloaded={info.subtitles.some((x) => /Baixada ·/.test(x.title ?? ''))}
                  onApplied={onSubApplied} onRemoved={() => { reloadInfo() }} />}
              </>}
              {activeTab === 'quality' && <>
                <MenuGroup items={versions.map((v) => ({ key: v.id, label: versionLabel(v, versions, true), on: v.id === id }))} onPick={(k) => { const v = versions.find((x) => x.id === k); setMenu(false); if (v) changeQuality(v) }} />
                <p className="mt-2 border-t border-white/10 px-3 py-3 text-xs text-zinc-400">Este episódio está na biblioteca em mais de uma qualidade. A troca continua do ponto atual.</p>
              </>}
              {activeTab === 'rate' && <MenuGroup items={[0.5, 0.75, 1, 1.25, 1.5, 2].map((r) => ({ key: r, label: r === 1 ? 'Normal' : r + 'x', on: r === rate }))} onPick={(k) => { setRate(Number(k)); setMenu(false) }} />}
              {activeTab === 'skip' && <>
                <MenuGroup items={[{ key: 0, label: 'Mostrar botão "Pular abertura"', on: !autoSkip }, { key: 1, label: 'Pular automaticamente', on: autoSkip }]} onPick={(k) => changeAutoSkip(k === 1)} />
                <p className="mt-2 border-t border-white/10 px-3 py-3 text-xs text-zinc-400">Vale para abertura e recapitulação, em todos os episódios. O encerramento e a abertura com cenas novas do episódio sempre mostram o botão.</p>
              </>}
            </div>
          </div>
        )}
        <div className={`absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/90 to-transparent px-3 pt-10 transition-opacity sm:px-4 ${uiVisible ? 'opacity-100' : 'pointer-events-none opacity-0'}`}
          style={{ paddingBottom: 'max(0.5rem, env(safe-area-inset-bottom))' }}>
          <div className="relative" onPointerMove={onSeekHover} onPointerDown={onSeekHover} onPointerLeave={() => setHover(undefined)}
            onPointerUp={(e) => { if (e.pointerType !== 'mouse') setHover(undefined) }} onPointerCancel={() => setHover(undefined)}>
            {hover && duration > 0 && <SeekPreview hover={hover} board={board} segment={info?.skips?.find((s) => hover.t >= s.start && hover.t < s.end)?.kind} />}
            <input type="range" min={0} max={Math.max(1, Math.floor(duration))} value={Math.floor(scrub ?? abs)} onChange={(e) => seekBar(Number(e.target.value))}
              className="seek mb-1 h-5 w-full cursor-pointer accent-accent-500" aria-label="Posição" />
            {dl?.downloading && (
              // trecho que já baixou (aproximado pelo tamanho): pular além dele espera o download chegar lá
              <div className="pointer-events-none absolute inset-x-2 bottom-0 h-0.5 overflow-hidden rounded bg-white/10" title="Já baixado">
                <div className="h-full bg-sky-400/80 transition-[width] duration-1000" style={{ width: `${Math.min(100, (dl.buffered / Math.max(1, dl.size)) * 100)}%` }} />
              </div>
            )}
          </div>
          <div className="flex min-w-0 items-center gap-0.5 text-sm sm:gap-1">
            <button ref={playBtn} onClick={toggle} className={ctl} aria-label="Reproduzir/Pausar">{playing ? <Pause size={22} fill="white" /> : <Play size={22} fill="white" />}</button>
            <button onClick={() => seek(abs - 10)} className={ctl} title="Voltar 10s (←)" aria-label="Voltar 10 segundos"><RotateCcw size={20} /></button>
            <button onClick={() => seek(abs + 10)} className={ctl} title="Avançar 10s (→)" aria-label="Avançar 10 segundos"><RotateCw size={20} /></button>
            <span className="ml-1 min-w-0 truncate whitespace-nowrap text-xs tabular-nums text-zinc-300 sm:text-sm">{fmt(abs)} / {fmt(duration)}</span>
            {!touch && (
              <span className="ml-2 hidden items-center gap-1 sm:flex">
                <button onClick={() => setMuted(!muted)} className={ctl} title="Mudo (m)" aria-label="Mudo">{muted || volume === 0 ? <VolumeX size={20} /> : <Volume2 size={20} />}</button>
                <input type="range" min={0} max={1} step={0.05} value={muted ? 0 : volume} onChange={(e) => { setVolume(Number(e.target.value)); setMuted(false) }} className="w-20 accent-accent-500" aria-label="Volume" />
              </span>
            )}
            <span className="ml-auto flex shrink-0 items-center gap-0.5 sm:gap-1">
              {touch && (
                <span className="relative">
                  <button onClick={() => { setVolOpen((o) => !o); setMenu(false) }} className={ctl} aria-label="Volume" aria-expanded={volOpen}>
                    {muted || volume === 0 ? <VolumeX size={20} /> : <Volume2 size={20} />}
                  </button>
                  {volOpen && (
                    <div className="absolute bottom-12 right-0 z-20 flex w-56 items-center gap-2 rounded-xl border border-white/10 bg-zinc-900/95 p-2 shadow-2xl backdrop-blur">
                      <button onClick={() => setMuted(!muted)} className={ctl} aria-label={muted ? 'Ativar som' : 'Mudo'}>{muted || volume === 0 ? <VolumeX size={20} /> : <Volume2 size={20} />}</button>
                      {volumeWorks
                        ? <input type="range" min={0} max={1} step={0.05} value={muted ? 0 : volume} onChange={(e) => { setVolume(Number(e.target.value)); setMuted(false) }}
                            className="h-8 min-w-0 flex-1 accent-accent-500" aria-label="Volume" />
                        : <span className="text-xs text-zinc-400">Use os botões de volume do aparelho.</span>}
                    </div>
                  )}
                </span>
              )}
              {file && file.episode != null && <Link to={`/episodes/${file.kind}/${encodeURIComponent(file.group)}`} title="Lista de episódios" aria-label="Lista de episódios" className="flex h-9 shrink-0 items-center gap-1 rounded-full px-2.5 text-xs font-semibold hover:bg-white/15 active:bg-white/25 sm:h-10 sm:px-3"><LayoutGrid size={16} /><span className="hidden sm:inline">Episódios</span></Link>}
              {prev && <button onClick={() => goTo(prev)} title="Episódio anterior" aria-label="Episódio anterior" className="flex h-9 shrink-0 items-center gap-1 rounded-full px-2.5 text-xs font-semibold hover:bg-white/15 active:bg-white/25 sm:h-10 sm:px-3"><SkipBack size={16} /><span className="hidden sm:inline">Anterior</span></button>}
              {next && <button onClick={() => goTo(next)} onMouseEnter={() => setNextHover('bar')} onMouseLeave={() => setNextHover(undefined)} aria-label={`Próximo episódio: ${nextLabel}`} className="relative flex h-9 min-w-0 shrink items-center gap-1 rounded-full px-2.5 text-xs font-semibold hover:bg-white/15 active:bg-white/25 sm:h-10 sm:px-3">{nextHover === 'bar' && nextPreview}<span className="hidden min-w-0 sm:inline"><span className="block leading-tight">Próximo</span>{next.episode != null && <span className="hidden max-w-[14rem] truncate text-[11px] font-normal leading-tight text-zinc-300 lg:block">{nextLabel}</span>}</span><SkipForward size={16} className="shrink-0" /></button>}
              {versions.length > 1 && <button onClick={() => { setTab('quality'); setMenu((m) => !(m && activeTab === 'quality')); setVolOpen(false) }} title="Trocar a qualidade" aria-label={`Qualidade: ${quality ?? 'desconhecida'}. Trocar`} className="hidden h-9 shrink-0 items-center rounded-full border border-white/30 px-2.5 text-xs font-bold hover:bg-white/15 active:bg-white/25 sm:flex">{quality ?? 'Qualidade'}</button>}
              <button onClick={() => { setMenu((m) => !m); setVolOpen(false) }} className={ctl} title="Áudio, legenda, qualidade e velocidade" aria-label="Configurações"><Settings size={20} /></button>
              <button onClick={fullscreen} className={ctl + (isTV ? ' tv-hidden' : '')} title="Tela cheia (f)" aria-label="Tela cheia">{expanded ? <Minimize size={20} /> : <Maximize size={20} />}</button>
            </span>
          </div>
        </div>
      </div>
      {err && <div className="mt-3"><Notice text={err} /></div>}
      <p className="mt-3 text-xs text-zinc-500">
        {remote ? 'Fonte de addon, passando pelo servidor. ' : ''}{mode === 'transcode' ? 'Convertendo no servidor para o navegador (vídeo/áudio incompatível ou faixa de áudio trocada). ' : 'Reprodução direta. '}
        {touch ? 'Toque duas vezes nas laterais para pular 10 s e no centro para pausar.' : 'Atalhos: espaço = pausar · ←/→ = ±10s · f = tela cheia · m = mudo · s = pular abertura.'}
      </p>
      {series.length > 1 && (
        <section className="mt-8">
          <h2 className="mb-4 font-display text-xl font-bold tracking-wide">Episódios<span className="ml-2 text-sm font-normal text-zinc-400">{file?.group}</span></h2>
          <EpisodeGrid files={series} guide={guide} currentId={id} onPick={onPickEpisode} version={progressVersion} />
        </section>
      )}
    </div>
  )
}
