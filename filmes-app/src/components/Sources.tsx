import { useEffect, useMemo, useRef, useState, type RefObject } from 'react'
import { Link } from 'react-router-dom'
import { Activity, AlertTriangle, CheckCircle2, Clock, Gauge, HardDrive, Info, Loader2, Magnet, MonitorPlay, Move, Play, Puzzle, RefreshCw, ShieldAlert, ShieldCheck, ShieldX, Users, WifiOff, Zap } from 'lucide-react'
import { score, streamAddons, streamsFor, subtitles as findSubtitles, type AddonResult, type Source, type Subtitle, type VideoFile } from '../lib/addons'
import { checkSource, cachedCheck, ratioOf, type Check, type Verdict } from '../lib/check'
import { play, type Skip } from '../lib/player'
import { fmtRate, startTorrent, stopTorrent, torrentHash, torrentStatus, torrentSupported, type TorrentStatus } from '../lib/torrent'
import { isDesktop } from '../lib/native'
import { getSettings, load, save } from '../lib/store'
import { cachedHashes, torboxKey, torboxLink } from '../lib/torbox'
import { SpeedBar, useRank } from './motion'
import { btn, btnGhost, Chip, Pill, Sheet, Spinner } from './ui'
import { Breu } from './Breu'
import { checkName, ident, marksFor, setMark, sourceId, verdictOf, type Expect, type NameCheck } from '../lib/sourceMatch'

/** O que o painel precisa saber do vídeo: ids para os addons, nomes para o player e o progresso. */
export type WatchCtx = {
  ref: string; title: string; cover?: string; banner?: string
  label: string; episode?: number; episodeTitle?: string
  types: string[]; ids: string[]; runtimeMin?: number; mal?: number; hasNext: boolean
  /** nomes e ano do título, para os addons que só acham pelo nome */
  titles?: string[]; year?: number; season?: number; seasonEpisode?: number; absolute?: number
}

const fmtSize = (b?: number) => (!b ? '' : b >= 1024 ** 3 ? (b / 1024 ** 3).toFixed(1).replace('.', ',') + ' GB' : Math.round(b / 1024 ** 2) + ' MB')
const LAST_ADDON = (ref: string) => 'filmes.lastAddon:' + ref

const VERDICT: Record<Verdict, { label: string; tone: 'good' | 'warn' | 'bad'; icon: typeof ShieldCheck }> = {
  ESTAVEL: { label: 'Estável', tone: 'good', icon: ShieldCheck },
  ATENCAO: { label: 'Com ressalvas', tone: 'warn', icon: ShieldAlert },
  INSTAVEL: { label: 'Instável', tone: 'bad', icon: ShieldX },
  OFFLINE: { label: 'Fora do ar', tone: 'bad', icon: WifiOff },
}

function Badge({ c }: { c: Check }) {
  const v = VERDICT[c.verdict]
  return <Pill tone={v.tone}><v.icon size={11} />{v.label}{c.real ? ` · ${c.real}p real` : ''}</Pill>
}

/** Como a fonte chega: link direto / TorBox (toca na hora) ou torrent (o computador baixa o filme enquanto toca). */
const direct = (s: Source, instant: boolean) => s.kind !== 'TORRENT' || instant
type Res = '4k' | 'fhd' | 'hd' | 'sd'
const resOf = (s: Source): Res | undefined => (s.resolution >= 2160 ? '4k' : s.resolution >= 1080 ? 'fhd' : s.resolution >= 720 ? 'hd' : s.resolution > 0 ? 'sd' : undefined)
const RES_LABEL: Record<Res, string> = { '4k': '4K', fhd: 'Full HD', hd: 'HD 720p', sd: 'SD' }

/** O que a fonte é, para conferir o nome: o arquivo, a descrição e se é torrent. */
const textOf = (s: Source) => ({ filename: s.filename, description: s.description, name: s.name, torrent: s.kind === 'TORRENT' })

/**
 * Fontes para o player comparar o áudio de uma fonte sem nome conferido: as de link direto, prontas (o "[TB download]"
 * faria o TorBox começar a baixar), com o nome conferido; primeiro as do mesmo idioma (dublado com dublado) e as mais leves.
 */
function referencesFor(s: Source, all: Source[], names: Map<string, NameCheck>) {
  if (names.get(s.key)?.verdict === 'ok') return []
  const seen = new Set<string>()
  return all.filter((x) => x.key !== s.key && x.kind === 'HTTP' && !!x.url && names.get(x.key)?.verdict === 'ok' && !/\bdownload\b|⬇/i.test(x.name))
    .sort((a, b) => Number(b.dub === s.dub) - Number(a.dub === s.dub) || (a.sizeBytes ?? 9e12) - (b.sizeBytes ?? 9e12))
    .filter((x) => !seen.has(x.url!) && !!seen.add(x.url!)).slice(0, 2)
    .map((x) => ({ url: x.url!, headers: x.headers, name: x.filename || x.description.split('\n')[0] || x.addon }))
}

/** fontes que já apareceram sem cor: não apagam de novo a cada vez que a lista abre */
const faded = new Set<string>()
/** Verdadeiro um instante depois de a fonte cair, para a cor sumir à vista. */
function useFaded(key: string, dead: boolean) {
  const [off, setOff] = useState(dead && faded.has(key))
  useEffect(() => {
    if (!dead) { setOff(false); return }
    const id = setTimeout(() => { faded.add(key); setOff(true) }, 120)
    return () => clearTimeout(id)
  }, [key, dead])
  return off || undefined
}

function SourceRow({ s, check, instant, name, onPick }: { s: Source; check?: Check; instant?: boolean; name?: NameCheck; onPick: () => void }) {
  const lines = s.description.split('\n').filter(Boolean)
  const dead = useFaded(s.key, check?.verdict === 'OFFLINE')
  const bad = name?.verdict === 'bad'
  return (
    <li data-k={s.key} data-dead={dead} className="fades rounded-2xl">
      <button onClick={onPick} className={`press flex w-full items-center gap-3 rounded-2xl border p-3 text-left ${bad ? 'border-red-500/40 bg-red-500/5 opacity-75' : 'border-line/60 bg-surface'}`}>
        <div className="grid w-14 shrink-0 place-items-center rounded-xl bg-surface2 py-2.5 text-center">
          <span className="text-base font-extrabold leading-none">{s.resolution >= 2160 ? '4K' : s.resolution ? s.resolution + 'p' : check?.real ? check.real + 'p' : '?'}</span>
          {!s.resolution && <span className="mt-1 text-[9px] font-bold text-muted">{check?.real ? 'real' : 'a testar'}</span>}
          {s.hdr && <span className="mt-1 text-[9px] font-bold text-fuchsia-400">{s.hdr === 'Dolby Vision' ? 'DV' : 'HDR'}</span>}
        </div>
        <div className="min-w-0 flex-1">
          <p className="line-clamp-2 break-words text-[13px] leading-snug">{lines.slice(0, 2).join(' · ') || s.name}</p>
          {bad && <p className="mt-0.5 text-[12px] font-semibold text-red-500">⚠ Parece outro vídeo: {name?.reason}</p>}
          <div className="mt-1.5 flex flex-wrap gap-1">
            <Pill tone="accent">{s.addon}</Pill>
            {name?.verdict === 'ok' && <Pill tone="good">✓ Confere</Pill>}
            {s.dub ? <Pill tone="good">Dublado</Pill> : s.ptbr && <Pill tone="good">Legenda PT</Pill>}
            {s.noPtbr && <Pill tone="warn">Sem PT-BR</Pill>}
            <Pill tone={direct(s, !!instant) ? 'good' : 'plain'}>{direct(s, !!instant) ? 'Assiste direto' : 'Baixa o filme'}</Pill>
            {instant ? <Pill tone="good"><Zap size={10} className="fill-current" />TorBox</Pill>
              : s.kind === 'TORRENT' && <Pill tone={s.seeders != null && s.seeders < 5 ? 'warn' : 'plain'}><Magnet size={10} />Torrent{s.seeders != null ? ` · ${s.seeders}` : ''}</Pill>}
            {s.sizeBytes ? <Pill>{fmtSize(s.sizeBytes)}</Pill> : null}
            {s.codec && <Pill>{s.codec}</Pill>}
            {check && <Badge c={check} />}
          </div>
          {check?.mbps != null && <span className="mt-2 block"><SpeedBar ratio={ratioOf(check.mbps, check.needMbps)!} /></span>}
        </div>
        <span className="grid h-10 w-10 shrink-0 place-items-center rounded-full bg-accent-500 text-onaccent"><Play size={18} className="ml-0.5 fill-current" /></span>
      </button>
    </li>
  )
}

function Metric({ icon: Icon, label, value }: { icon: typeof Clock; label: string; value: string }) {
  return (
    <div className="rounded-xl bg-surface2/70 px-3 py-2">
      <div className="flex items-center gap-1 text-[10px] font-semibold uppercase tracking-wide text-muted"><Icon size={11} />{label}</div>
      <div className="mt-0.5 text-sm font-bold">{value}</div>
    </div>
  )
}

const mbps = (v?: number) => (v == null ? '—' : v.toFixed(1).replace('.', ',') + ' Mb/s')

/** Resultado do teste: estabilidade, velocidade contra a necessária e a qualidade real do vídeo. */
export function CheckPanel({ c }: { c: Check }) {
  const v = VERDICT[c.verdict]
  const tone = { good: 'border-emerald-500/40 bg-emerald-500/10', warn: 'border-amber-500/40 bg-amber-500/10', bad: 'border-red-500/40 bg-red-500/10' }[v.tone]
  const ratio = c.mbps && c.needMbps ? c.mbps / c.needMbps : undefined
  return (
    <div className="space-y-3">
      <div className={`rounded-2xl border p-4 ${tone}`}>
        <p className="flex items-center gap-2 font-bold">{c.verdict === 'ESTAVEL' ? <Breu mood="feliz" className="mascot -my-1 w-11 shrink-0" /> : <v.icon size={18} />}{c.headline}</p>
        {c.issues.length ? (
          <ul className="mt-2 space-y-1.5 text-[13px]">{c.issues.map((i) => <li key={i} className="flex gap-2"><AlertTriangle size={14} className="mt-0.5 shrink-0 opacity-70" />{i}</li>)}</ul>
        ) : <p className="mt-1 flex items-center gap-2 text-[13px]"><CheckCircle2 size={14} />Conexão rápida e constante no teste: deve tocar sem parar.</p>}
        {ratio != null && (
          <div className="mt-3">
            <div className="relative h-2 overflow-hidden rounded-full bg-fg/10">
              <div className={`h-full rounded-full ${ratio >= 1.5 ? 'bg-emerald-500' : ratio >= 1 ? 'bg-amber-500' : 'bg-red-500'}`} style={{ width: `${Math.min(100, (ratio / 2) * 100)}%` }} />
              <div className="absolute inset-y-0 left-1/2 w-0.5 bg-fg/60" />
            </div>
            <div className="mt-1 flex justify-between text-[11px] text-muted"><span>Fonte: <b className="text-fg">{mbps(c.mbps)}</b></span><span>Vídeo precisa: ~{mbps(c.needMbps)}</span></div>
          </div>
        )}
      </div>
      <div className="grid grid-cols-2 gap-2">
        <Metric icon={Gauge} label="Velocidade" value={mbps(c.mbps)} />
        <Metric icon={Clock} label="Resposta" value={c.ttfbMs == null ? '—' : (c.ttfbMs / 1000).toFixed(1).replace('.', ',') + ' s'} />
        <Metric icon={Move} label="Pular trechos" value={c.seekable == null ? '—' : c.seekable ? 'Sim' : 'Não'} />
        <Metric icon={Activity} label="Taxa do vídeo" value={mbps(c.bitrateMbps)} />
      </div>
      {(c.real || c.claimed) && (
        <div className="rounded-2xl border border-line/60 bg-surface p-3">
          <p className="flex items-center gap-2 text-sm font-semibold"><MonitorPlay size={15} className="text-accent-400" />Qualidade
            {c.tier && <span className={`ml-auto text-xs font-bold ${c.tier === 'ALTA' || c.tier === 'BOA' ? 'text-emerald-500' : c.tier === 'MEDIA' ? 'text-amber-500' : 'text-red-500'}`}>{{ ALTA: 'Alta', BOA: 'Boa', MEDIA: 'Média', BAIXA: 'Baixa' }[c.tier]}</span>}</p>
          <p className="mt-1 text-[13px] text-muted">
            {c.real ? <>Real: <b className="text-fg">{c.real}p</b> ({c.width}×{c.height})</> : 'Resolução real: conferida ao abrir o player'}
            {c.claimed ? <> · Anunciada: <b className="text-fg">{c.claimed}p</b>{c.real ? (c.real >= c.claimed ? ' ✓' : ' ✗') : ''}</> : null}
          </p>
          {c.tierNote && <p className="mt-1 text-xs text-muted">{c.tierNote}</p>}
        </div>
      )}
      {c.notes.map((n) => <p key={n} className="flex gap-2 text-xs text-muted"><Info size={13} className="mt-0.5 shrink-0" />{n}</p>)}
    </div>
  )
}

/** Andamento do torrent antes de abrir o player: conectando, carregando o começo do vídeo, procurando a legenda. */
type TorrentPhase = { step: 'connecting' | 'buffering' | 'subtitles' | 'error'; status?: TorrentStatus; error?: string }

function TorrentProgress({ phase, onOpenNow }: { phase: TorrentPhase; onOpenNow?: () => void }) {
  const st = phase.status
  if (phase.step === 'error') {
    return <div className="rounded-2xl border border-red-500/40 bg-red-500/10 p-4 text-[13px]"><p className="flex items-center gap-2 font-bold"><ShieldX size={16} />Não deu para abrir o torrent</p><p className="mt-1">{phase.error}</p></div>
  }
  const title = phase.step === 'connecting' ? 'Procurando quem compartilha…' : phase.step === 'buffering' ? 'Carregando o começo do vídeo…' : 'Procurando legenda em português…'
  const pct = Math.round((st?.buffer ?? 0) * 100)
  return (
    <div className="rounded-2xl border border-line/60 bg-surface p-4">
      <p className="flex items-center gap-2 font-semibold"><Loader2 size={18} className="shrink-0 animate-spin text-accent-400" />{title}</p>
      {phase.step === 'buffering' && (
        <div className="mt-3 h-2 overflow-hidden rounded-full bg-fg/10"><div className="h-full rounded-full bg-accent-500 transition-all" style={{ width: `${Math.max(4, pct)}%` }} /></div>
      )}
      <div className="mt-3 grid grid-cols-2 gap-2">
        <Metric icon={Users} label="Conexões" value={String(st?.peers ?? 0)} />
        <Metric icon={Gauge} label="Velocidade" value={fmtRate(st?.rate)} />
      </div>
      {st?.name && <p className="mt-2 truncate text-[11px] text-muted">{st.name}</p>}
      <p className="mt-2 text-xs text-muted">{phase.step === 'connecting'
        ? 'Com poucos participantes isso pode levar até um minuto.'
        : 'O vídeo baixa enquanto você assiste; ao fechar o player, o arquivo é apagado.'}</p>
      {phase.step === 'buffering' && onOpenNow && <button className={btnGhost + ' mt-3 w-full'} onClick={onOpenNow}><Play size={15} />Abrir o player já</button>}
    </div>
  )
}

/** Fonte pronta no TorBox: o que acontece ao tocar, e o andamento (pedindo o link, procurando a legenda). */
type TbPhase = { step: 'link' | 'subtitles' | 'error'; error?: string }

function TorboxInfo({ s, phase }: { s: Source; phase?: TbPhase }) {
  if (phase?.step === 'error') {
    return <div className="rounded-2xl border border-red-500/40 bg-red-500/10 p-4 text-[13px]"><p className="flex items-center gap-2 font-bold"><ShieldX size={16} />Não deu para abrir pelo TorBox</p><p className="mt-1">{phase.error}</p></div>
  }
  if (phase) {
    return (
      <div className="rounded-2xl border border-line/60 bg-surface p-4">
        <p className="flex items-center gap-2 font-semibold"><Loader2 size={18} className="shrink-0 animate-spin text-accent-400" />{phase.step === 'link' ? 'Pedindo o link ao TorBox…' : 'Procurando legenda em português…'}</p>
      </div>
    )
  }
  return (
    <div className="space-y-2 rounded-2xl border border-emerald-500/40 bg-emerald-500/10 p-4 text-[13px]">
      <p className="flex items-center gap-2 font-bold"><Zap size={16} className="fill-current text-emerald-500" />Pronto no TorBox: toca na hora</p>
      <p className="text-muted">Este torrent já está nos servidores do TorBox. O vídeo vem por link direto, como uma fonte normal: começa em segundos, dá para avançar à vontade e o celular não baixa nem compartilha nada pelo torrent.</p>
      <div className="grid grid-cols-2 gap-2">
        <Metric icon={HardDrive} label="Tamanho" value={fmtSize(s.sizeBytes) || '—'} />
        <Metric icon={Users} label="Compartilhando" value={s.seeders == null ? '—' : String(s.seeders)} />
      </div>
      {s.codec === 'HEVC' && <p className="flex gap-2 text-xs text-muted"><Info size={13} className="mt-0.5 shrink-0" />HEVC (H.265): celulares recentes tocam pelo hardware; nos antigos, prefira H.264.</p>}
    </div>
  )
}

function TorrentInfo({ s }: { s: Source }) {
  return (
    <div className="space-y-2 rounded-2xl border border-line/60 bg-surface p-4 text-[13px]">
      <p className="flex items-center gap-2 font-bold"><Magnet size={16} className="text-accent-400" />Torrent: toca baixando</p>
      <p className="text-muted">O app baixa só este vídeo, na ordem, e começa a tocar em alguns segundos. Ao fechar o player, o arquivo é apagado.</p>
      <div className="grid grid-cols-2 gap-2">
        <Metric icon={Users} label="Compartilhando" value={s.seeders == null ? '—' : String(s.seeders)} />
        <Metric icon={HardDrive} label="Tamanho" value={fmtSize(s.sizeBytes) || '—'} />
      </div>
      {s.seeders != null && s.seeders < 5 && <p className="flex gap-2 text-amber-500"><AlertTriangle size={14} className="mt-0.5 shrink-0" />Poucas pessoas compartilhando: pode demorar ou travar.</p>}
      {s.codec === 'HEVC' && <p className="flex gap-2 text-xs text-muted"><Info size={13} className="mt-0.5 shrink-0" />HEVC (H.265): celulares recentes tocam pelo hardware; nos antigos, prefira H.264.</p>}
      {!isDesktop && <p className="flex gap-2 text-xs text-muted"><Info size={13} className="mt-0.5 shrink-0" />No 4G, usa os seus dados (o tamanho acima, mais um pouco de envio).</p>}
    </div>
  )
}

/**
 * Painel com as fontes dos addons para um episódio (ou filme). As de cada addon aparecem assim que ele responde.
 * {@code autoAddon}: ao vir do episódio anterior, toca sozinho a melhor fonte deste addon.
 */
export default function SourcesSheet({ ctx, onClose: close_, autoAddon, inline }: { ctx: WatchCtx; onClose: () => void; autoAddon?: string; inline?: boolean }) {
  const settings = getSettings()
  const addons = useMemo(() => streamAddons(), [])
  const [results, setResults] = useState<Record<string, AddonResult>>({})
  const [filter, setFilter] = useState<'all' | 'dub' | 'ptbr' | 'tb' | 'hdr'>('all')
  const [res, setRes] = useState<Res>()
  const [how, setHow] = useState<'direct' | 'torrent'>()
  const [addonF, setAddonF] = useState<string>()
  const [picked, setPicked] = useState<Source>()
  const [check, setCheck] = useState<Check>()
  const [checking, setChecking] = useState(false)
  /** velocidade medida até agora no teste em andamento, contra a que o vídeo precisa */
  const [live, setLive] = useState<number>()
  const [starting, setStarting] = useState(false)
  const [tphase, setTphase] = useState<TorrentPhase>()
  const [tbPhase, setTbPhase] = useState<TbPhase>()
  /** torrents que já estão no cache do TorBox (tocam por link direto) */
  const [tb, setTb] = useState<Set<string>>(new Set())
  const tbOn = !!torboxKey()
  const openNow = useRef<() => void>()
  // na página (computador), "fechar" só volta para a tabela
  const onClose = () => { if (!inline) return close_(); setPicked(undefined); setCheck(undefined); setTbPhase(undefined); setTphase(undefined); setStarting(false) }
  const cancelled = useRef(false)
  /** torrent começando (ainda não entregue ao player): se o painel sumir, ele é cancelado */
  const torrentBusy = useRef<string | false>(false)
  useEffect(() => () => { if (torrentBusy.current) { cancelled.current = true; stopTorrent(torrentBusy.current) } }, [])
  const [, setTick] = useState(0)
  const subsP = useRef<Promise<Subtitle[]>>()
  const skipsP = useRef<Promise<Skip[]>>()

  /** episódio na temporada: acha o arquivo certo nos pacotes de temporada ("S02E05") */
  const episodes = [ctx.seasonEpisode]
  const preferDub = settings.audio === 'dub'
  // conferência do nome das fontes e as marcadas (erradas, pela pessoa ou pelo player, ou conferidas pelo áudio)
  const video = `${ctx.ref}:${ctx.episode ?? 0}`
  const movie = ctx.types.includes('movie')
  const expect = useMemo<Expect>(() => ({ titles: ctx.titles?.length ? ctx.titles : [ctx.title], year: ctx.year, season: ctx.season, episode: ctx.seasonEpisode, movie }),
    []) // eslint-disable-line react-hooks/exhaustive-deps
  const [marks, setMarks] = useState(() => marksFor(video))
  useEffect(() => {
    const on = () => setMarks(marksFor(video))
    window.addEventListener('sourceMarks', on)
    return () => window.removeEventListener('sourceMarks', on)
  }, [video])
  const lookup = { types: ctx.types, ids: ctx.ids, titles: ctx.titles, year: ctx.year, episode: ctx.episode, season: ctx.season, seasonEpisode: ctx.seasonEpisode, absolute: ctx.absolute }

  useEffect(() => {
    let alive = true
    for (const a of addons) {
      streamsFor(a, lookup).then((r) => { if (alive) setResults((m) => ({ ...m, [a.url]: r })) })
    }
    // as legendas já começam a ser buscadas: quando a pessoa escolher a fonte, estão prontas
    subsP.current = findSubtitles(ctx.types, ctx.ids)
    skipsP.current = Promise.resolve([])
    return () => { alive = false }
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  const pending = addons.filter((a) => !results[a.url])
  const all = Object.values(results).flatMap((r) => r.sources)
  const names = useMemo(() => new Map(all.map((s) => [s.key, verdictOf(checkName(textOf(s), expect), marks[ident(sourceId(s))])])),
    [all.length, marks]) // eslint-disable-line react-hooks/exhaustive-deps
  const isBad = (s: Source) => names.get(s.key)?.verdict === 'bad'
  /** o que o player precisa para conferir a fonte, e onde guardar o resultado */
  const verifyOf = (s: Source) => ({
    verify: { expectedMin: ctx.runtimeMin, movie, refs: referencesFor(s, all, names) },
    mark: { video, id: ident(sourceId(s)) },
  })
  const markWrong = (s: Source) => {
    const id = ident(sourceId(s))
    setMark(video, id, marks[id] === 'bad' ? null : 'bad')
    setMarks(marksFor(video))
  }
  const instant = (s: Source) => s.kind === 'TORRENT' && tb.has(torrentHash(s) ?? '')
  // com o TorBox, os torrents chegam a cada addon que responde: pergunta quais já estão prontos lá
  const hashKey = tbOn ? [...new Set(all.filter((s) => s.kind === 'TORRENT').map((s) => torrentHash(s)).filter(Boolean))].sort().join(',') : ''
  useEffect(() => {
    if (!hashKey) return
    let alive = true
    cachedHashes(hashKey.split(',')).then((set) => { if (alive) setTb(set) }).catch(() => undefined)
    return () => { alive = false }
  }, [hashKey])
  const torrents = settings.torrents && torrentSupported()
  // o que está pronto no TorBox toca mesmo com os torrents desligados: vem por link direto, sem usar o torrent
  const playable = all.filter((s) => s.kind === 'HTTP' || instant(s) || (torrents && s.kind === 'TORRENT'))
  const hidden = all.length - playable.length
  const errors = Object.values(results).filter((r) => r.error)
  const ordered = playable
    .filter((s) => (filter === 'dub' ? s.dub : filter === 'ptbr' ? s.ptbr : filter === 'hdr' ? !!s.hdr : filter === 'tb' ? instant(s) : true) && (!res || resOf(s) === res) && (!how || (how === 'direct') === direct(s, instant(s))) && (!addonF || s.addon === addonF))
    // fonte que parece outro vídeo vai para o fim
    .sort((a, b) => score(b, cachedCheck(b.key)?.verdict, instant(b), preferDub) - (isBad(b) ? 1000 : 0) - score(a, cachedCheck(a.key)?.verdict, instant(a), preferDub) + (isBad(a) ? 1000 : 0)
      || (b.sizeBytes ?? 0) - (a.sizeBytes ?? 0))
  const listRef = useRef<HTMLUListElement>(null)
  const shown = useRank(ordered, (s) => s.key, listRef, !picked)
  const addonNames = [...new Set(playable.map((s) => s.addon))]

  // espera só um pouco: o que não chegar a tempo fica de fora, para não atrasar o vídeo
  const wait = <T,>(p: Promise<T> | undefined, ms: number, fb: T) => Promise.race([p ?? Promise.resolve(fb), new Promise<T>((r) => setTimeout(() => r(fb), ms))])
  const merge = (a: Subtitle[], b: Subtitle[]) => [...a, ...b.filter((x) => !a.some((y) => y.url === x.url))]
  const ptCount = (l: Subtitle[]) => l.filter((x) => x.lang.startsWith('pt')).length

  /**
   * Legendas sempre procuradas, como na web: pelos ids do episódio (já em andamento desde que o painel abriu) e pelo
   * arquivo (nome e, no torrent, o hash do OpenSubtitles, que acha a legenda feita para ele). Sem nenhuma em
   * português, espera um pouco mais pelos addons de legenda.
   */
  const findAllSubs = async (s: Source, file?: VideoFile) => {
    const byFile = (file?.filename || file?.videoHash || s.filename || s.subtitles.length) ? findSubtitles(ctx.types, ctx.ids, s, file).catch(() => [] as Subtitle[]) : undefined
    let subs = merge(await wait(byFile, 6000, [] as Subtitle[]), await wait(subsP.current, 4000, [] as Subtitle[]))
    if (!ptCount(subs)) subs = merge(subs, await wait(subsP.current, 6000, [] as Subtitle[]))
    return subs
  }

  const start = async (s: Source) => {
    if (instant(s)) return startTB(s)
    if (s.kind === 'TORRENT') return startT(s)
    if (starting) return
    setStarting(true)
    try {
      const [subs, skips] = await Promise.all([findAllSubs(s), wait(skipsP.current, 1500, [] as Skip[])])
      save(LAST_ADDON(ctx.ref), s.addonUrl)
      play({
        ref: ctx.ref, title: ctx.title, cover: ctx.cover, banner: ctx.banner, episode: ctx.episode, episodeTitle: ctx.episodeTitle,
        label: ctx.label, source: s, subtitles: subs, skips, hasNext: ctx.hasNext, ...verifyOf(s),
      })
      onClose()
    } finally { setStarting(false) }
  }

  /** Torrent pronto no TorBox: pede o link direto do arquivo, acha a legenda (com o hash que o TorBox informa) e abre o player. */
  const startTB = async (s: Source) => {
    if (starting) return
    setStarting(true)
    cancelled.current = false
    setTbPhase({ step: 'link' })
    try {
      const l = await torboxLink(s, episodes, ctx.season)
      if (cancelled.current) return
      setTbPhase({ step: 'subtitles' })
      const [subs, skips] = await Promise.all([
        findAllSubs(s, { filename: l.filename, videoHash: l.videoHash, videoSize: l.size }),
        wait(skipsP.current, 1500, [] as Skip[]),
      ])
      if (cancelled.current) return
      save(LAST_ADDON(ctx.ref), s.addonUrl)
      play({
        ref: ctx.ref, title: ctx.title, cover: ctx.cover, banner: ctx.banner, episode: ctx.episode, episodeTitle: ctx.episodeTitle,
        label: ctx.label, source: { ...s, kind: 'HTTP', url: l.url, headers: {}, filename: l.filename, sizeBytes: l.size }, subtitles: subs, skips, hasNext: ctx.hasNext, ...verifyOf(s),
      })
      setTbPhase(undefined)
      onClose()
    } catch (e) {
      if (!cancelled.current) setTbPhase({ step: 'error', error: (e as Error).message })
    } finally { setStarting(false) }
  }

  /** Torrent: começa no aparelho, espera o começo do vídeo (e o fim, onde fica o índice), acha a legenda e abre o player. */
  const startT = async (s: Source) => {
    if (starting) return
    setStarting(true)
    cancelled.current = false
    torrentBusy.current = torrentHash(s) ?? false
    setTphase({ step: 'connecting' })
    let poll: ReturnType<typeof setInterval> | undefined
    const update = (step: TorrentPhase['step']) => torrentStatus().then((st) => { if (!cancelled.current) setTphase((p) => (p?.step === 'error' ? p : { step: p?.step === 'subtitles' ? 'subtitles' : step, status: st })) }).catch(() => undefined)
    try {
      poll = setInterval(() => update('connecting'), 1000)
      const t = await startTorrent(s, episodes, ctx.season)
      if (cancelled.current) return
      clearInterval(poll)
      // começo do vídeo: até ficar pronto, ou até a pessoa pedir para abrir já
      let st: TorrentStatus = { state: 'buffering' }
      let now = false
      openNow.current = () => { now = true }
      const t0 = Date.now()
      while (!cancelled.current && !now) {
        st = await torrentStatus()
        setTphase({ step: 'buffering', status: st })
        if (st.state === 'ready' || st.state === 'idle') break
        if (Date.now() - t0 > 120_000) { now = true; break }
        await new Promise((r) => setTimeout(r, 700))
      }
      openNow.current = undefined
      if (cancelled.current) return
      setTphase({ step: 'subtitles', status: st })
      const [subs, skips] = await Promise.all([
        findAllSubs(s, { filename: t.name, videoHash: st.videoHash, videoSize: st.videoSize }),
        wait(skipsP.current, 1500, [] as Skip[]),
      ])
      if (cancelled.current) return
      save(LAST_ADDON(ctx.ref), s.addonUrl)
      play({
        ref: ctx.ref, title: ctx.title, cover: ctx.cover, banner: ctx.banner, episode: ctx.episode, episodeTitle: ctx.episodeTitle,
        label: ctx.label, source: { ...s, filename: t.name }, subtitles: subs, skips, hasNext: ctx.hasNext, torrent: { hash: t.hash, url: t.url }, ...verifyOf(s),
      })
      torrentBusy.current = false
      onClose()
    } catch (e) {
      // o Android já desfaz o torrent nos próprios erros; aqui só o que falhou depois de ele começar
      if (!cancelled.current) { setTphase({ step: 'error', error: (e as Error).message }); if (torrentBusy.current) stopTorrent(torrentBusy.current); torrentBusy.current = false }
    } finally {
      if (poll) clearInterval(poll)
      setStarting(false)
    }
  }

  const cancelTorrent = () => { const h = torrentBusy.current || (picked && torrentHash(picked)) || undefined; cancelled.current = true; torrentBusy.current = false; openNow.current = undefined; setTphase(undefined); setStarting(false); stopTorrent(h) }

  // próximo episódio automático: assim que o addon da vez responder, toca a melhor fonte dele
  const autoDone = useRef(false)
  useEffect(() => {
    if (!autoAddon || autoDone.current) return
    const r = results[autoAddon]
    if (!r) return
    autoDone.current = true
    const best = r.sources.filter((s) => (s.kind === 'HTTP' || instant(s) || (torrents && s.kind === 'TORRENT')) && !isBad(s)).sort((a, b) => score(b, undefined, instant(b)) - score(a, undefined, instant(a)))[0]
    if (best) { if (best.kind === 'TORRENT') setPicked(best); start(best) }
  }, [results]) // eslint-disable-line react-hooks/exhaustive-deps

  const pick = (s: Source) => {
    setPicked(s); setCheck(cachedCheck(s.key)); setTbPhase(undefined)
    if (s.kind !== 'HTTP' || cachedCheck(s.key)) return
    setChecking(true)
    setLive(undefined)
    checkSource(s, ctx.runtimeMin, setLive).then((c) => { setCheck(c); setTick((t) => t + 1) })
      .catch((e) => setCheck({ verdict: 'ATENCAO', headline: 'Não deu para testar', issues: [(e as Error).message], notes: [] }))
      .finally(() => setChecking(false))
  }

  let sheet: JSX.Element | null = null
  if (picked) {
    const isTb = instant(picked)
    const isT = picked.kind === 'TORRENT' && !isTb
    const close = () => { cancelled.current = true; if (tphase) cancelTorrent(); onClose() }
    sheet = (
      <Sheet title={ctx.title} subtitle={ctx.label} onClose={close}>
        <p className="mb-3 line-clamp-3 break-words text-xs text-muted"><b className="text-fg">{picked.addon}</b> · {picked.description || picked.name}</p>
        {isBad(picked) && (
          <div className="mb-3 flex gap-2 rounded-2xl border border-red-500/40 bg-red-500/10 p-3 text-[13px]">
            <AlertTriangle size={15} className="mt-0.5 shrink-0 text-red-500" />
            <p><b>Esta fonte parece ser outro vídeo.</b> {names.get(picked.key)?.reason}</p>
          </div>
        )}
        {picked.noPtbr && (
          <div className="mb-3 flex gap-2 rounded-2xl border border-amber-500/40 bg-amber-500/10 p-3 text-[13px]">
            <AlertTriangle size={15} className="mt-0.5 shrink-0 text-amber-500" />
            <p>Esta versão não tem legenda nem áudio em português embutidos. O app procura uma legenda no OpenSubtitles, mas nos lançamentos mais novos às vezes ainda não há.
              {playable.some((x) => x.ptbr && x.key !== picked.key) ? ' Para assistir com legenda, prefira uma fonte com PT-BR (filtro PT-BR).' : ''}</p>
          </div>
        )}
        {isTb && !tphase ? <TorboxInfo s={picked} phase={tbPhase} />
          : isT || tphase ? (tphase ? <TorrentProgress phase={tphase} onOpenNow={tphase.step === 'buffering' ? () => openNow.current?.() : undefined} /> : <TorrentInfo s={picked} />)
          : checking ? (
          <div className="flex items-center gap-3 rounded-2xl border border-line/60 bg-surface p-4">
            <Breu mood="foco" className="mascot w-14 shrink-0" />
            <div><p className="flex items-center gap-2 font-semibold"><Loader2 size={15} className="animate-spin text-accent-400" />Testando a fonte…</p><p className="text-xs text-muted">Velocidade, estabilidade e a resolução real do vídeo. Leva poucos segundos; dá para assistir sem esperar.</p><div className="mt-2.5"><SpeedBar ratio={live ?? 0} /></div></div>
          </div>
        ) : check && <CheckPanel c={check} />}
        <div className="mt-4 flex gap-2">
          {tphase && tphase.step !== 'error' ? (
            <button className={btnGhost + ' flex-1 py-3.5'} onClick={cancelTorrent}>Cancelar</button>
          ) : isTb && tbPhase?.step === 'error' && torrents ? (
            // o TorBox falhou: o mesmo torrent ainda toca pelo próprio celular
            <button className={btn + ' flex-1 py-3.5 text-base'} disabled={starting} onClick={() => { setTbPhase(undefined); startT(picked) }}>
              <Magnet size={18} />Tocar pelo celular
            </button>
          ) : (
            <button className={btn + ' flex-1 py-3.5 text-base'} disabled={starting || (!isT && !isTb && check?.verdict === 'OFFLINE')} data-play onClick={() => start(picked)}>
              {starting ? <Loader2 size={18} className="animate-spin" /> : isTb ? <Zap size={18} className="fill-current" /> : <Play size={18} className="fill-current" />}
              {starting ? 'Abrindo…' : isT ? (tphase?.step === 'error' ? 'Tentar de novo' : 'Assistir') : isTb ? (tbPhase?.step === 'error' ? 'Tentar de novo' : 'Assistir') : check?.verdict === 'INSTAVEL' ? 'Assistir mesmo assim' : checking ? 'Assistir agora' : 'Assistir'}
            </button>
          )}
          <button className={btnGhost} onClick={() => { cancelled.current = true; if (tphase) cancelTorrent(); setTbPhase(undefined); setStarting(false); setPicked(undefined); setCheck(undefined) }}>Outra fonte</button>
        </div>
        {!tphase && (
          <button className="mt-3 w-full py-2 text-xs font-semibold text-muted" onClick={() => { markWrong(picked); if (!isBad(picked)) { setPicked(undefined); setCheck(undefined) } }}>
            {marks[ident(sourceId(picked))] === 'bad' ? 'Desmarcar: a fonte é deste título' : '⚑ Fonte errada (outro filme ou episódio)'}
          </button>
        )}
      </Sheet>
    )
  }
  if (sheet && !inline) return sheet

  const list = (
      addons.length === 0 ? (
        <div className="rounded-2xl border border-line/60 bg-surface p-4 text-sm">
          <p className="flex items-center gap-2 font-semibold"><Puzzle size={16} className="text-accent-400" />Nenhum addon de fontes instalado</p>
          <p className="mt-1 text-muted">Os vídeos vêm dos addons. Instale um na aba Addons (há sugestões prontas).</p>
          <Link to="/addons" onClick={onClose} className={btn + ' mt-3'}>Ir para Addons</Link>
        </div>
      ) : (
        <>
          <div className="no-scrollbar -mx-5 mb-3 flex gap-1.5 overflow-x-auto px-5">
            <Chip on={filter === 'all' && !addonF && !res && !how} onClick={() => { setFilter('all'); setAddonF(undefined); setRes(undefined); setHow(undefined) }}>Todas ({playable.length})</Chip>
            <Chip on={filter === 'dub'} onClick={() => setFilter(filter === 'dub' ? 'all' : 'dub')}>Dublado ({playable.filter((s) => s.dub).length})</Chip>
            <Chip on={filter === 'ptbr'} onClick={() => setFilter(filter === 'ptbr' ? 'all' : 'ptbr')}>Português</Chip>
            {(['4k', 'fhd', 'hd', 'sd'] as Res[]).map((r) => {
              const n = playable.filter((s) => resOf(s) === r).length
              return (n > 0 || res === r) && <Chip key={r} on={res === r} onClick={() => setRes(res === r ? undefined : r)}>{RES_LABEL[r]} ({n})</Chip>
            })}
            {playable.some((s) => s.hdr) && <Chip on={filter === 'hdr'} onClick={() => setFilter(filter === 'hdr' ? 'all' : 'hdr')}>HDR / Dolby Vision ({playable.filter((s) => s.hdr).length})</Chip>}
            <Chip on={how === 'direct'} onClick={() => setHow(how === 'direct' ? undefined : 'direct')}>Assiste direto ({playable.filter((s) => direct(s, instant(s))).length})</Chip>
            {torrents && <Chip on={how === 'torrent'} onClick={() => setHow(how === 'torrent' ? undefined : 'torrent')}>Baixa o filme ({playable.filter((s) => !direct(s, instant(s))).length})</Chip>}
            {tb.size > 0 && <Chip on={filter === 'tb'} onClick={() => setFilter(filter === 'tb' ? 'all' : 'tb')}><Zap size={12} className="mr-0.5 inline fill-current" />TorBox ({playable.filter(instant).length})</Chip>}
            {addonNames.map((n) => <Chip key={n} on={addonF === n} onClick={() => setAddonF(addonF === n ? undefined : n)}>{n}</Chip>)}
          </div>
          {pending.length > 0 && (
            <p className="mb-3 flex items-center gap-2 text-xs text-muted"><Breu mood="foco" className="mascot w-9 shrink-0" /><Loader2 size={13} className="shrink-0 animate-spin" />Consultando: {pending.map((a) => a.manifest.name).join(', ')}</p>
          )}
          {autoAddon && !autoDone.current && <Spinner label="Abrindo o próximo episódio…" />}
          {shown.length > 0 ? inline ? <SourceTable listRef={listRef} sources={shown} instant={instant} onPick={pick} /> : <ul ref={listRef} className="space-y-2">{shown.map((s) => <SourceRow key={s.key} s={s} check={cachedCheck(s.key)} instant={instant(s)} name={names.get(s.key)} onPick={() => pick(s)} />)}</ul>
            : pending.length === 0 && (
              <div className="rounded-2xl border border-line/60 bg-surface p-4 text-sm text-muted">
                {playable.length ? 'Nenhuma fonte com esse filtro.' : (ctx.episode != null ? 'Os addons não encontraram fontes para este episódio.' : 'Os addons não encontraram fontes para este filme.')}
                {!playable.length && <p className="mt-2 text-xs">Adicione mais addons na aba Addons. Lançamentos novos podem levar algumas horas para aparecer.</p>}
              </div>
            )}
          {hidden > 0 && <p className="mt-3 text-xs text-muted">{hidden} {hidden === 1 ? 'fonte oculta' : 'fontes ocultas'}{!settings.torrents ? ': os torrents estão desligados em Mais → Reprodução.' : ' (links que só abrem no navegador).'}</p>}
          {errors.length > 0 && <p className="mt-2 flex items-start gap-1.5 text-xs text-amber-500"><AlertTriangle size={13} className="mt-0.5 shrink-0" />Fora do ar agora: {errors.map((e) => e.addon.manifest.name).join(', ')}</p>}
          {pending.length === 0 && (
            <button className={btnGhost + ' mt-4 w-full'} onClick={() => { setResults({}); for (const a of addons) streamsFor(a, lookup).then((r) => setResults((m) => ({ ...m, [a.url]: r }))) }}>
              <RefreshCw size={15} />Consultar de novo
            </button>
          )}
          <p className="mt-4 text-[11px] text-muted">Toque numa fonte: o app testa a velocidade e a resolução real antes de tocar.{tbOn ? ' ⚡ TorBox: torrent já pronto no TorBox, toca na hora por link direto.' : ''}</p>
        </>
      )
  )
  if (inline) return <><h2 className="display mb-3 text-2xl">Fontes</h2>{list}{sheet}</>
  return <Sheet title={ctx.title} subtitle={ctx.label} onClose={onClose} tall>{list}</Sheet>
}

/** As fontes em tabela, como no desenho do computador: qualidade, fonte, áudio, tamanho e estabilidade. */
function SourceTable({ listRef, sources, instant, onPick }: { listRef: RefObject<HTMLUListElement>; sources: Source[]; instant: (s: Source) => boolean; onPick: (s: Source) => void }) {
  const cols = 'grid grid-cols-[64px_minmax(0,1fr)_130px_120px_80px_120px_96px] items-center gap-3 px-3'
  const state = { ESTAVEL: ['Estável', 'bg-emerald-400'], ATENCAO: ['Com ressalvas', 'bg-amber-400'], INSTAVEL: ['Instável', 'bg-red-500'], OFFLINE: ['Fora do ar', 'bg-red-500'] } as Record<string, string[]>
  return (
    <ul ref={listRef} className="space-y-2">
      <li className={cols + ' text-[10px] uppercase tracking-wider text-muted'}><span>Qualidade</span><span>Fonte</span><span>Áudio / legenda</span><span>Como assiste</span><span>Tamanho</span><span>Estabilidade</span></li>
      {sources.map((s, i) => {
        const [label, dot] = state[cachedCheck(s.key)?.verdict ?? ''] ?? ['Não testada', 'bg-line']
        return (
          <li key={s.key} data-k={s.key} data-dead={cachedCheck(s.key)?.verdict === 'OFFLINE' || undefined} className={cols + ' fades rounded-lg border bg-surface py-2.5 text-xs ' + (i === 0 ? 'border-accent-500' : 'border-transparent')}>
            <span className="justify-self-start rounded bg-surface2 px-2 py-1 font-bold">{s.resolution >= 2160 ? '4K' : s.resolution ? `${s.resolution}p` : '—'}</span>
            <span className="min-w-0"><b className="block truncate text-[13px]">{s.addon}{instant(s) ? ' ⚡' : ''}</b><span className="block truncate text-muted">{s.description || s.name}</span></span>
            <span className="text-muted">{s.dub ? 'Dublado' : s.ptbr ? 'Legenda PT-BR' : '—'}</span>
            <span className={direct(s, instant(s)) ? 'text-emerald-400' : 'text-muted'}>{direct(s, instant(s)) ? 'Assiste direto' : 'Baixa o filme'}</span>
            <span className="text-muted">{s.sizeBytes ? (s.sizeBytes / 1e9 >= 1 ? `${(s.sizeBytes / 1e9).toFixed(1).replace('.', ',')} GB` : `${Math.round(s.sizeBytes / 1e6)} MB`) : '—'}</span>
            <span className="flex items-center gap-1.5 text-muted"><span className={'h-2 w-2 rounded-full ' + dot} /><span className="min-w-0 flex-1">{label}{cachedCheck(s.key)?.mbps != null && <span className="mt-1 block"><SpeedBar ratio={ratioOf(cachedCheck(s.key)!.mbps, cachedCheck(s.key)!.needMbps)!} /></span>}</span></span>
            <button className={(i === 0 ? btn : btnGhost) + ' py-2 text-xs'} onClick={() => onPick(s)}><Play size={13} className="fill-current" />Assistir</button>
          </li>
        )
      })}
    </ul>
  )
}

export const lastAddon = (ref: string) => load<string | null>(LAST_ADDON(ref), null)
