import { useCallback, useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react'
import { ArrowLeft, AudioLines, Captions, Loader2, Maximize, Minimize, Pause, Play, RotateCcw, RotateCw, SkipForward, Volume2, VolumeX } from 'lucide-react'
import { bestSub, firstAudio, isPt, isStyled, isTextSub, mergeCues, mimeOf, needsConversion, playConverted, probe, type Probe } from '../lib/convert'
import { nativeCall } from '../lib/native'
import { curtain } from '../../../shared/curtain'
import { reduced, TIME } from '../../../shared/motion'
import { Opening, SkipPill, useBubble, useHops } from './PlayerMotion'
import { setDesktopPlayer, type DesktopPayload } from '../lib/player'
import { cleanCue, isAss, mergeAss, parseSubtitles, subtitleAt, type Cue } from '../lib/subtitles'
import { useStyledSubtitles } from './StyledSubtitles'
import { load, POS_KEY, save } from '../lib/store'
import { stopTorrent } from '../lib/torrent'

/** Player do computador: o vídeo roda na própria janela, com os controles, o áudio e as legendas do app. */

type AudioTrack = { language: string; label: string; enabled: boolean }
type Video = HTMLVideoElement & { audioTracks?: ArrayLike<AudioTrack> & EventTarget }

const SKIP = { op: 'Pular abertura', ed: 'Pular encerramento', recap: 'Pular recapitulação' }
const NAMES: Record<string, string> = { pt: 'Português', por: 'Português', pob: 'Português (Brasil)', en: 'Inglês', eng: 'Inglês', es: 'Espanhol', spa: 'Espanhol', ja: 'Japonês', jpn: 'Japonês', fr: 'Francês', fre: 'Francês', de: 'Alemão', ger: 'Alemão', it: 'Italiano', ita: 'Italiano' }
const langName = (lang: string, label: string, i: number) => NAMES[lang.toLowerCase()] ?? (label || lang || `Faixa ${i + 1}`)
const clock = (s: number) => {
  if (!Number.isFinite(s)) return '0:00'
  const t = Math.max(0, Math.floor(s)), h = Math.floor(t / 3600), m = Math.floor(t / 60) % 60
  return (h ? `${h}:${String(m).padStart(2, '0')}` : String(m)) + ':' + String(t % 60).padStart(2, '0')
}
/** Classe da resolução real (os filmes largos têm menos linhas que o nome da resolução). */
const resolutionClass = (w: number, h: number) => w >= 3200 || h >= 1800 ? 2160 : w >= 2300 || h >= 1300 ? 1440 : w >= 1700 || h >= 900 ? 1080 : w >= 1100 || h >= 650 ? 720 : w >= 800 || h >= 440 ? 480 : h
const resolutionName = (r: number) => (r >= 2160 ? '4K' : r + 'p')
const SIZES = { p: 0.8, m: 1, g: 1.3 }
/** Uma legenda: as frases em texto e, quando o formato é ASS, o original com os estilos. */
type Subtitle = { cues: Cue[]; ass: string }
const EMPTY: Subtitle = { cues: [], ass: '' }

export default function DesktopPlayer() {
  const [request, setRequest] = useState<(DesktopPayload & { id: number }) | null>(null)
  useEffect(() => {
    let id = 0
    setDesktopPlayer((p) => setRequest({ ...p, id: ++id }))
    return () => setDesktopPlayer(null)
  }, [])
  return request ? <Screen key={request.id} p={request} onDone={() => setRequest((r) => (r?.id === request.id ? null : r))} /> : null
}

function Screen({ p, onDone }: { p: DesktopPayload; onDone: () => void }) {
  const video = useRef<Video>(null)
  const [src, setSrc] = useState('')
  const [error, setError] = useState('')
  const [time, setTime] = useState(0)
  const [duration, setDuration] = useState(0)
  const [buffered, setBuffered] = useState(0)
  const [paused, setPaused] = useState(false)
  const [loading, setLoading] = useState(true)
  const [volume, setVolume] = useState(() => load('player.volume', 1))
  const [muted, setMuted] = useState(false)
  const [full, setFull] = useState(false)
  const [visible, setVisible] = useState(true)
  const [menu, setMenu] = useState<'audio' | 'subs' | null>(null)
  const [audios, setAudios] = useState<{ name: string; on: boolean; lang: string }[]>([])
  const [embedded, setEmbedded] = useState<{ name: string; lang: string; index: number }[]>([])
  /** 'off', 'in:N' (faixa do arquivo) ou 'ex:N' (baixada) */
  const [sub, setSub] = useState('off')
  const [delay, setDelay] = useState(0)
  const [line, setLine] = useState('')
  // a de dentro do vídeo e a baixada ficam separadas: o conversor segue lendo a de dentro mesmo com a outra na tela
  const [inner, setInner] = useState(EMPTY)
  const [outer, setOuter] = useState(EMPTY)
  const chosen = useRef(false)
  const autoSkipped = useRef(new Set<number>())
  const closed = useRef(false)
  /** o vídeo já tocou uma vez: a abertura sai */
  const [started, setStarted] = useState(false)
  const [clapped, setClapped] = useState(false)
  const track = useRef<HTMLDivElement>(null)
  const hide = useRef<number>()
  /** Windows: tocando pelo conversor do app (áudio e legendas que o navegador não lê); null: direto */
  const [conv, setConv] = useState<{ info: Probe; mime: string; audio: number; sub: number } | null>(null)
  const [checked, setChecked] = useState(window.Native?.platform !== 'windows' || p.hls)
  const resume = useRef(p.startMs / 1000)
  const [size, setSize] = useState<{ w: number; h: number } | null>(null)
  const [notice, setNotice] = useState('')

  const external = [...p.subtitles].sort((a, b) => Number(isPt(b.lang)) - Number(isPt(a.lang))).slice(0, 12)

  // Se o vídeo não abrir em 12 s, tenta de novo pelo repasse local do app (às vezes o link direto trava no navegador)
  const [viaProxy, setViaProxy] = useState(false)
  const [waited, setWaited] = useState(0)
  const ready = useRef(false)
  const direct = () => { chosen.current = false; setInner(EMPTY); setSub('off'); setConv(null) }
  // antes de abrir no Windows: o que há no arquivo, e se o navegador dá conta sozinho
  useEffect(() => {
    if (checked) return
    let cancelled = false
    probe(p.url, p.headers).then((info) => {
      const mime = info.video && info.duration > 0 ? mimeOf(info.video, info.audio.length > 0) : null
      if (cancelled || !mime || !needsConversion(info) || !window.MediaSource?.isTypeSupported(mime)) return
      const audio = firstAudio(info.audio, p.dubFirst)
      const dubbed = p.dubFirst && isPt(info.audio[audio]?.lang ?? '')
      const inside = dubbed ? -1 : bestSub(info.subs)
      setEmbedded(info.subs.map((t, index) => ({ index, lang: t.lang, name: t.title || langName(t.lang, '', index), text: isTextSub(t) })).filter((t) => t.text))
      setAudios(info.audio.map((t, i) => ({ lang: t.lang, name: langName(t.lang, t.title, i), on: i === audio })))
      const outside = external.findIndex((s) => isPt(s.lang))
      if (inside >= 0) setSub('in:' + inside)
      else if (!dubbed && !p.ptbr && outside >= 0) setSub('ex:' + outside)
      chosen.current = true
      setConv({ info, mime, audio, sub: inside })
    }).catch(() => undefined).finally(() => { if (!cancelled) setChecked(true) })
    return () => { cancelled = true }
  }, [p]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const v = video.current
    if (!conv || !v) return
    setLoading(true)
    const stop = playConverted(v, {
      url: p.url, headers: p.headers, ...conv, start: resume.current,
      onSubtitle: (text) => setInner((old) => ({ cues: mergeCues(old.cues, text), ass: isStyled(conv.info.subs[conv.sub]) ? mergeAss(old.ass, text) : '' })),
      // o conversor não deu conta: tenta direto, como antes
      onFail: () => { resume.current = v.currentTime || resume.current; direct() },
    })
    return () => { if (v.currentTime > 0) resume.current = v.currentTime; stop() }
  }, [conv, p])
  useEffect(() => {
    if (!checked || conv) return
    nativeCall<{ url: string }>('media.url', { url: p.url, headers: p.headers, proxy: viaProxy }).then((r) => setSrc(r.url)).catch((e) => setError((e as Error).message))
  }, [p, viaProxy, checked, conv])
  useEffect(() => {
    if (!checked) return
    const t0 = Date.now()
    const id = window.setInterval(() => {
      if (ready.current) { window.clearInterval(id); return }
      const s = Math.floor((Date.now() - t0) / 1000)
      setWaited(s)
      if (s >= 12 && !viaProxy && !conv) { window.clearInterval(id); setViaProxy(true) }
    }, 1000)
    return () => window.clearInterval(id)
  }, [viaProxy, checked, conv])

  const close = useCallback((ended = false, next = false, wait = 0) => {
    if (closed.current) return
    closed.current = true
    const v = video.current
    const total = v && Number.isFinite(v.duration) ? v.duration : 0
    const result = { position: ended ? total : v?.currentTime || p.startMs / 1000, duration: total, ended, next, width: v?.videoWidth, height: v?.videoHeight }
    if (v) { v.pause(); v.removeAttribute('src'); v.load() }
    nativeCall('fullscreen', { on: false }).catch(() => undefined)
    if (p.torrent) stopTorrent(p.torrentHash)
    // o próximo episódio cresce por cima do player, que só sai depois de coberto
    if (wait) window.setTimeout(onDone, wait)
    else onDone()
    window.__playerClosed?.(JSON.stringify(result))
  }, [p, onDone])
  const next = useCallback(() => {
    if (closed.current) return
    curtain(document.querySelector('[data-next]'), p.art, TIME.enter)
    close(false, true, reduced() ? 0 : TIME.enter)
  }, [p, close])

  const toggle = useCallback(() => { const v = video.current; if (!v) return; if (v.paused) v.play().catch(() => undefined); else v.pause() }, [])
  const seek = useCallback((to: number) => {
    const v = video.current
    if (v && Number.isFinite(v.duration)) { v.currentTime = Math.min(Math.max(0, to), Math.max(0, v.duration - 1)); setTime(v.currentTime) }
  }, [])
  const [leap, wave] = useHops(useCallback((s: number) => { if (video.current) seek(video.current.currentTime + s) }, [seek]))
  const [overTrack, bubble] = useBubble(track, (ratio) => clock(ratio * duration))
  const fullscreen = useCallback((on: boolean) => { setFull(on); nativeCall('fullscreen', { on }).catch(() => undefined) }, [])
  const wake = useCallback(() => {
    setVisible(true)
    clearTimeout(hide.current)
    hide.current = window.setTimeout(() => setVisible(false), 3000)
  }, [])

  /** Faixas que o próprio arquivo traz; na primeira vez, escolhe o áudio e a legenda conforme os Ajustes. */
  const readTracks = useCallback(() => {
    const v = video.current
    if (!v || conv) return
    const list = v.audioTracks ? Array.from(v.audioTracks) : []
    const tracks = Array.from(v.textTracks)
    // 'hidden': o app lê a faixa e desenha; ligada, o navegador desenharia a mesma frase por cima
    tracks.forEach((t) => { t.mode = 'hidden' })
    const subs = tracks.map((t, index) => ({ index, lang: t.language, name: langName(t.language, t.label, index) }))
    setEmbedded(subs)
    if (!chosen.current) {
      if (p.dubFirst) { const pt = list.findIndex((a) => isPt(a.language)); if (pt >= 0 && !list[pt].enabled) list.forEach((a, i) => { a.enabled = i === pt }) }
      const dubbed = p.dubFirst && list.some((a) => isPt(a.language))
      const inside = subs.find((t) => isPt(t.lang))
      const outside = external.findIndex((s) => isPt(s.lang))
      if (dubbed) setSub('off')
      else if (inside) setSub('in:' + inside.index)
      else if (!p.ptbr && outside >= 0) setSub('ex:' + outside)
    }
    setAudios(list.map((a, i) => ({ lang: a.language, name: langName(a.language, a.label, i), on: a.enabled })))
  }, [p, conv]) // eslint-disable-line react-hooks/exhaustive-deps

  // legenda baixada
  useEffect(() => {
    setOuter(EMPTY)
    setLine('')
    if (!sub.startsWith('ex:')) return
    let cancelled = false
    const s = external[Number(sub.slice(3))]
    if (s) nativeCall<{ text: string }>('subtitle', { url: s.url }).then((r) => { if (!cancelled) setOuter({ cues: parseSubtitles(r.text), ass: isAss(r.text) ? r.text : '' }) }).catch(() => undefined)
    return () => { cancelled = true }
  }, [sub]) // eslint-disable-line react-hooks/exhaustive-deps

  const current = sub.startsWith('ex:') ? outer : sub.startsWith('in:') ? inner : EMPTY
  const styled = useStyledSubtitles(video, conv ? 'conversor' : src, current.ass, delay, sub.startsWith('in:') && conv ? { url: p.url, headers: p.headers, fonts: conv.info.fonts } : null)

  // qual frase mostrar agora (com o ajuste de atraso)
  useEffect(() => {
    const timer = setInterval(() => {
      const v = video.current
      if (!v) return
      let text = ''
      if (styled) text = ''
      else if (sub !== 'off' && (conv || sub.startsWith('ex:'))) text = subtitleAt(current.cues, v.currentTime, delay)
      else if (sub.startsWith('in:')) {
        const t = v.textTracks[Number(sub.slice(3))]
        // faixas ASS chegam com os campos do formato antes do texto
        text = [...new Set(Array.from(t?.activeCues ?? []).map((c) => cleanCue((c as VTTCue).text.replace(/^\d+,\d+,[^,]*,[^,]*,\d+,\d+,\d+,[^,]*,/, ''))))].join('\n')
      }
      setLine(text)
    }, 120)
    return () => clearInterval(timer)
  }, [sub, delay, conv, current, styled])

  // guarda o ponto de tempos em tempos (se a janela fechar no meio)
  useEffect(() => {
    const timer = setInterval(() => {
      const v = video.current
      if (v && !v.paused && v.currentTime > 5) save(POS_KEY(p.ref, p.episode), v.currentTime)
    }, 5000)
    return () => clearInterval(timer)
  }, [p])

  /** abertura, recapitulação ou encerramento em andamento (tempos do AniSkip, em segundos) */
  const skip = p.skips.find((s) => time >= s.start && time < s.end - 1)
  useEffect(() => {
    if (!skip || !p.autoSkip || skip.kind === 'ed' || autoSkipped.current.has(skip.start)) return
    autoSkipped.current.add(skip.start)
    seek(skip.end)
  }, [skip, p, seek])

  useEffect(() => {
    window.__playerOpen = true
    wake()
    return () => { window.__playerOpen = false; clearTimeout(hide.current) }
  }, [wake])

  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const v = video.current
      if (!v || e.ctrlKey || e.metaKey) return
      const k = e.key.toLowerCase()
      if (k === ' ' || k === 'k') toggle()
      else if (e.altKey && k === 'arrowleft') close()
      else if (k === 'arrowleft') leap(-1)
      else if (k === 'arrowright') leap(1)
      else if (k === 'arrowup') setVolume((x) => Math.min(1, x + 0.05))
      else if (k === 'arrowdown') setVolume((x) => Math.max(0, x - 0.05))
      else if (k === 'f') fullscreen(!full)
      else if (k === 'm') setMuted((x) => !x)
      else if (k === 'n' && p.hasNext) next()
      else if (k === 'escape') { if (menu) setMenu(null); else if (full) fullscreen(false); else close() }
      else return
      e.preventDefault()
      e.stopImmediatePropagation()
      wake()
    }
    window.addEventListener('keydown', key, true)
    return () => window.removeEventListener('keydown', key, true)
  }, [toggle, leap, next, close, fullscreen, wake, full, menu, p])

  useEffect(() => { if (video.current) { video.current.volume = volume; video.current.muted = muted } save('player.volume', volume) }, [volume, muted, src])

  const pickAudio = (i: number) => {
    if (conv) { setAudios((a) => a.map((x, n) => ({ ...x, on: n === i }))); setConv({ ...conv, audio: i }); return }
    const list = video.current?.audioTracks
    if (list) Array.from(list).forEach((a, n) => { a.enabled = n === i })
    setAudios((a) => a.map((x, n) => ({ ...x, on: n === i })))
  }
  const pickSub = (value: string) => {
    chosen.current = true
    setSub(value)
    if (conv && value.startsWith('in:') && Number(value.slice(3)) !== conv.sub) { setInner(EMPTY); setConv({ ...conv, sub: Number(value.slice(3)) }) }
  }
  const real = size ? resolutionClass(size.w, size.h) : 0
  const worse = p.advertised > 0 && real > 0 && real < p.advertised
  useEffect(() => {
    if (!worse || !size) return
    setNotice(`Qualidade real: ${resolutionName(real)} (${size.w}×${size.h}), menor que a anunciada (${resolutionName(p.advertised)}).`)
    const id = window.setTimeout(() => setNotice(''), 6000)
    return () => clearTimeout(id)
  }, [worse]) // eslint-disable-line react-hooks/exhaustive-deps
  const show = visible || paused || !!menu || !!error

  return (
    <div className={'fixed inset-0 z-[1000] select-none bg-black text-white ' + (show ? '' : 'cursor-none')} onMouseMove={wake} onMouseDown={(e) => e.button === 3 && close()}>
      {(src || conv) && (
        <video key={conv ? 'conversor' : 'direto'} ref={video} src={conv ? undefined : src} autoPlay className="h-full w-full" onClick={toggle} onDoubleClick={() => fullscreen(!full)}
          onLoadedMetadata={(e) => {
            ready.current = true
            const v = e.currentTarget as Video
            setDuration(v.duration)
            if (v.videoWidth) setSize({ w: v.videoWidth, h: v.videoHeight })
            if (conv) return
            if (resume.current > 0 && resume.current < v.duration - 5) v.currentTime = resume.current
            // as faixas aparecem um pouco depois dos dados do vídeo
            setTimeout(readTracks, 600)
            v.textTracks.onaddtrack = () => readTracks()
          }}
          onPlaying={() => { setLoading(false); setPaused(false); setStarted(true) }} onPause={() => setPaused(true)} onWaiting={() => setLoading(true)} onCanPlay={() => setLoading(false)}
          onDurationChange={(e) => setDuration(e.currentTarget.duration)}
          onTimeUpdate={(e) => {
            const v = e.currentTarget
            setTime(v.currentTime)
            let end = 0
            for (let i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= v.currentTime + 1) end = Math.max(end, v.buffered.end(i))
            setBuffered(end)
          }}
          onEnded={() => close(true)}
          onError={() => conv ? direct() : setError('Não deu para tocar esta fonte. Volte e escolha outra.')} />
      )}

      <Opening art={p.art} ready={started || !!error} onClap={() => setClapped(true)} />
      {wave}

      {line && <p className={'anime-sub pointer-events-none absolute inset-x-0 whitespace-pre-line px-8 text-center ' + (show ? 'bottom-28' : 'bottom-10')}
        style={{ '--sub-scale': SIZES[p.subtitleSize] } as CSSProperties}>{line}</p>}

      {notice && <p className="pointer-events-none absolute left-1/2 top-20 -translate-x-1/2 rounded-full bg-black/80 px-4 py-2 text-center text-xs font-semibold">{notice}</p>}
      {loading && clapped && !error && <Loader2 className="pointer-events-none absolute left-1/2 top-1/2 -ml-6 -mt-6 animate-spin" size={48} />}
      {loading && !error && waited >= 3 && !ready.current && <p className="pointer-events-none absolute left-1/2 top-1/2 mt-10 -translate-x-1/2 text-sm text-white/80">Abrindo o vídeo… {waited}s{viaProxy ? ' (pelo repasse do app)' : ''}</p>}
      {error && <div className="absolute inset-0 grid place-items-center p-8 text-center"><p className="max-w-md text-sm">{error}</p></div>}

      {skip && <SkipPill key={skip.start} label={SKIP[skip.kind]} paused={paused} controls={show} onClick={() => seek(skip.end)} />}

      <div className={'absolute inset-x-0 top-0 flex items-center gap-3 bg-gradient-to-b from-black/80 to-transparent p-4 transition-opacity ' + (show ? '' : 'pointer-events-none opacity-0')}>
        <Btn label="Voltar (Esc)" onClick={() => close()}><ArrowLeft size={22} /></Btn>
        <div className="min-w-0"><p className="truncate font-bold">{p.title}</p><p className="truncate text-xs text-white/70">{p.subtitle}</p></div>
        <div className="flex-1" />
        {real > 0 && <span className={'shrink-0 rounded-full px-3 py-1 text-xs font-bold ' + (worse ? 'bg-amber-700/90' : 'bg-black/70')}>
          {resolutionName(real)}{worse ? ` · anunciado ${resolutionName(p.advertised)}` : p.advertised > 0 ? ' ✓' : ''}</span>}
      </div>

      <div className={'absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/90 to-transparent px-5 pb-4 pt-10 transition-opacity ' + (show ? '' : 'pointer-events-none opacity-0')}>
        <div ref={track} className="relative flex h-5 items-center" {...overTrack}>
          {duration > 0 && bubble}
          <div className="absolute inset-x-0 h-1 overflow-hidden rounded bg-white/25">
            <div className="absolute h-full bg-white/40" style={{ width: (duration ? (buffered / duration) * 100 : 0) + '%' }} />
            <div className="absolute h-full bg-accent-500" style={{ width: (duration ? (time / duration) * 100 : 0) + '%' }} />
          </div>
          <input type="range" aria-label="Posição" min={0} max={duration || 0} step="any" value={time} onChange={(e) => seek(Number(e.target.value))}
            className="relative w-full cursor-pointer appearance-none bg-transparent [&::-webkit-slider-thumb]:h-3.5 [&::-webkit-slider-thumb]:w-3.5 [&::-webkit-slider-thumb]:appearance-none [&::-webkit-slider-thumb]:rounded-full [&::-webkit-slider-thumb]:bg-white" />
        </div>
        <div className="mt-1 flex items-center gap-1">
          <Btn label="Pausar ou tocar (espaço)" onClick={toggle}>{paused ? <Play size={24} fill="currentColor" /> : <Pause size={24} fill="currentColor" />}</Btn>
          <Btn label="Voltar 10 segundos" onClick={() => leap(-1)}><RotateCcw size={20} /></Btn>
          <Btn label="Avançar 10 segundos" onClick={() => leap(1)}><RotateCw size={20} /></Btn>
          <Btn label="Sem som (m)" onClick={() => setMuted(!muted)}>{muted || volume === 0 ? <VolumeX size={20} /> : <Volume2 size={20} />}</Btn>
          <input type="range" aria-label="Volume" min={0} max={1} step={0.01} value={muted ? 0 : volume} onChange={(e) => { setMuted(false); setVolume(Number(e.target.value)) }} className="w-24 accent-white" />
          <span className="ml-2 text-xs tabular-nums">{clock(time)} / {clock(duration)}</span>
          <div className="flex-1" />
          {p.hasNext && <button data-next title="Próximo episódio (n)" onClick={next} className="mr-1 flex items-center gap-2 rounded-lg bg-white/15 px-3 py-2 text-xs font-semibold hover:bg-white/25"><SkipForward size={16} />Próximo episódio</button>}
          {audios.length > 1 && <Btn label="Áudio" onClick={() => setMenu(menu === 'audio' ? null : 'audio')}><AudioLines size={20} /></Btn>}
          <Btn label="Legendas" onClick={() => setMenu(menu === 'subs' ? null : 'subs')}><Captions size={20} /></Btn>
          <Btn label="Tela cheia (f)" onClick={() => fullscreen(!full)}>{full ? <Minimize size={20} /> : <Maximize size={20} />}</Btn>
        </div>
      </div>

      {menu && (
        <div className="absolute bottom-24 right-5 max-h-[60vh] w-72 overflow-y-auto rounded-2xl bg-neutral-900/95 p-2 shadow-xl">
          {menu === 'audio' ? audios.map((a, i) => <Option key={i} on={a.on} onClick={() => pickAudio(i)}>{a.name}</Option>) : (
            <>
              <Option on={sub === 'off'} onClick={() => pickSub('off')}>Sem legenda</Option>
              {embedded.map((t) => <Option key={'in' + t.index} on={sub === 'in:' + t.index} onClick={() => pickSub('in:' + t.index)}>{t.name} <small className="text-white/50">do vídeo</small></Option>)}
              {external.map((s, i) => <Option key={'ex' + i} on={sub === 'ex:' + i} onClick={() => pickSub('ex:' + i)}>{s.label || langName(s.lang, '', i)}</Option>)}
              {sub.startsWith('ex:') && (
                <div className="mt-2 flex items-center justify-between border-t border-white/10 px-2 pt-2 text-xs">
                  <button className="rounded-lg bg-white/10 px-3 py-1" onClick={() => setDelay((d) => d - 0.5)}>Antes</button>
                  <span>Atraso: {delay.toFixed(1).replace('.', ',')} s</span>
                  <button className="rounded-lg bg-white/10 px-3 py-1" onClick={() => setDelay((d) => d + 0.5)}>Depois</button>
                </div>
              )}
            </>
          )}
        </div>
      )}
    </div>
  )
}

const Btn = ({ label, onClick, children }: { label: string; onClick: () => void; children: ReactNode }) =>
  <button title={label} aria-label={label} onClick={(e) => { e.currentTarget.blur(); onClick() }} className="rounded-full p-2 hover:bg-white/15">{children}</button>
const Option = ({ on, onClick, children }: { on: boolean; onClick: () => void; children: ReactNode }) =>
  <button onClick={onClick} className={'block w-full rounded-xl px-3 py-2 text-left text-sm ' + (on ? 'bg-accent-500 font-bold' : 'hover:bg-white/10')}>{children}</button>
