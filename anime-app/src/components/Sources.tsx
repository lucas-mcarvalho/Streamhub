import { useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { Activity, AlertTriangle, CheckCircle2, Clock, Gauge, Info, Loader2, Magnet, MonitorPlay, Move, Play, Puzzle, RefreshCw, ShieldAlert, ShieldCheck, ShieldX, WifiOff } from 'lucide-react'
import { score, streamAddons, streamsFor, subtitles as findSubtitles, type AddonResult, type Source, type Subtitle } from '../lib/addons'
import { checkSource, cachedCheck, type Check, type Verdict } from '../lib/check'
import { skips as findSkips, type Skip } from '../lib/anilist'
import { play } from '../lib/player'
import { getSettings, load, save } from '../lib/store'
import { btn, btnGhost, Chip, Pill, Sheet, Spinner } from './ui'

/** O que o painel precisa saber do vídeo: ids para os addons, nomes para o player e o progresso. */
export type WatchCtx = {
  ref: string; title: string; cover?: string; banner?: string
  label: string; episode?: number; episodeTitle?: string
  types: string[]; ids: string[]; runtimeMin?: number; mal?: number; hasNext: boolean
  /** nomes e ano do anime, para os addons que só acham pelo nome (ex.: AnimesFHD) */
  titles?: string[]; year?: number; season?: number; seasonEpisode?: number; absolute?: number
}

const fmtSize = (b?: number) => (!b ? '' : b >= 1024 ** 3 ? (b / 1024 ** 3).toFixed(1).replace('.', ',') + ' GB' : Math.round(b / 1024 ** 2) + ' MB')
const LAST_ADDON = (ref: string) => 'anime.lastAddon:' + ref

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

function SourceRow({ s, check, onPick }: { s: Source; check?: Check; onPick: () => void }) {
  const lines = s.description.split('\n').filter(Boolean)
  return (
    <li>
      <button onClick={onPick} className="press flex w-full items-center gap-3 rounded-2xl border border-line/60 bg-surface p-3 text-left">
        <div className="grid w-14 shrink-0 place-items-center rounded-xl bg-surface2 py-2.5 text-center">
          <span className="text-base font-extrabold leading-none">{s.resolution >= 2160 ? '4K' : s.resolution ? s.resolution + 'p' : check?.real ? check.real + 'p' : '?'}</span>
          {!s.resolution && <span className="mt-1 text-[9px] font-bold text-muted">{check?.real ? 'real' : 'a testar'}</span>}
          {s.hdr && <span className="mt-1 text-[9px] font-bold text-fuchsia-400">{s.hdr === 'Dolby Vision' ? 'DV' : 'HDR'}</span>}
        </div>
        <div className="min-w-0 flex-1">
          <p className="line-clamp-2 break-words text-[13px] leading-snug">{lines.slice(0, 2).join(' · ') || s.name}</p>
          <div className="mt-1.5 flex flex-wrap gap-1">
            <Pill tone="accent">{s.addon}</Pill>
            {s.ptbr && <Pill tone="good">PT-BR</Pill>}
            {s.dub && <Pill>Dublado</Pill>}
            {s.kind === 'TORRENT' && <Pill><Magnet size={10} />Torrent</Pill>}
            {s.sizeBytes ? <Pill>{fmtSize(s.sizeBytes)}</Pill> : null}
            {s.codec && <Pill>{s.codec}</Pill>}
            {check && <Badge c={check} />}
          </div>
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
        <p className="flex items-center gap-2 font-bold"><v.icon size={18} />{c.headline}</p>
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

/**
 * Painel com as fontes dos addons para um episódio (ou filme). As de cada addon aparecem assim que ele responde.
 * {@code autoAddon}: ao vir do episódio anterior, toca sozinho a melhor fonte deste addon.
 */
export default function SourcesSheet({ ctx, onClose, autoAddon }: { ctx: WatchCtx; onClose: () => void; autoAddon?: string }) {
  const settings = getSettings()
  const addons = useMemo(() => streamAddons(), [])
  const [results, setResults] = useState<Record<string, AddonResult>>({})
  const [filter, setFilter] = useState<'all' | 'ptbr' | 'hd'>('all')
  const [addonF, setAddonF] = useState<string>()
  const [picked, setPicked] = useState<Source>()
  const [check, setCheck] = useState<Check>()
  const [checking, setChecking] = useState(false)
  const [starting, setStarting] = useState(false)
  const [, setTick] = useState(0)
  const subsP = useRef<Promise<Subtitle[]>>()
  const skipsP = useRef<Promise<Skip[]>>()

  const lookup = { types: ctx.types, ids: ctx.ids, titles: ctx.titles, year: ctx.year, episode: ctx.episode, season: ctx.season, seasonEpisode: ctx.seasonEpisode, absolute: ctx.absolute }

  useEffect(() => {
    let alive = true
    for (const a of addons) {
      streamsFor(a, lookup).then((r) => { if (alive) setResults((m) => ({ ...m, [a.url]: r })) })
    }
    // legendas e aberturas já começam a ser buscadas: quando a pessoa escolher a fonte, estão prontas
    subsP.current = findSubtitles(ctx.types, ctx.ids)
    skipsP.current = ctx.episode != null ? findSkips(ctx.mal, ctx.episode) : Promise.resolve([])
    return () => { alive = false }
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  const pending = addons.filter((a) => !results[a.url])
  const all = Object.values(results).flatMap((r) => r.sources)
  const playable = all.filter((s) => s.kind === 'HTTP' || (settings.showTorrents && s.kind !== 'EXTERNAL'))
  const hidden = all.length - playable.length
  const errors = Object.values(results).filter((r) => r.error)
  const shown = playable
    .filter((s) => (filter === 'ptbr' ? s.ptbr : filter === 'hd' ? s.resolution >= 1080 : true) && (!addonF || s.addon === addonF))
    .sort((a, b) => score(b, cachedCheck(b.key)?.verdict) - score(a, cachedCheck(a.key)?.verdict) || (b.sizeBytes ?? 0) - (a.sizeBytes ?? 0))
  const addonNames = [...new Set(playable.map((s) => s.addon))]

  const start = async (s: Source) => {
    if (starting) return
    setStarting(true)
    try {
      // espera as legendas só um pouco: o que não chegar a tempo fica de fora, para não atrasar o vídeo
      const wait = <T,>(p: Promise<T> | undefined, ms: number, fb: T) => Promise.race([p ?? Promise.resolve(fb), new Promise<T>((r) => setTimeout(() => r(fb), ms))])
      const fromSource = s.subtitles.length ? await findSubtitles(ctx.types, [], s).catch(() => []) : []
      const [subs, skips] = await Promise.all([wait(subsP.current, 2500, [] as Subtitle[]), wait(skipsP.current, 1500, [] as Skip[])])
      save(LAST_ADDON(ctx.ref), s.addonUrl)
      play({
        ref: ctx.ref, title: ctx.title, cover: ctx.cover, banner: ctx.banner, episode: ctx.episode, episodeTitle: ctx.episodeTitle,
        label: ctx.label, source: s, subtitles: [...fromSource, ...subs.filter((x) => !fromSource.some((f) => f.url === x.url))], skips, hasNext: ctx.hasNext,
      })
      onClose()
    } finally { setStarting(false) }
  }

  // próximo episódio automático: assim que o addon da vez responder, toca a melhor fonte dele
  const autoDone = useRef(false)
  useEffect(() => {
    if (!autoAddon || autoDone.current) return
    const r = results[autoAddon]
    if (!r) return
    autoDone.current = true
    const best = r.sources.filter((s) => s.kind === 'HTTP').sort((a, b) => score(b) - score(a))[0]
    if (best) start(best)
  }, [results]) // eslint-disable-line react-hooks/exhaustive-deps

  const pick = (s: Source) => {
    setPicked(s); setCheck(cachedCheck(s.key))
    if (s.kind !== 'HTTP' || cachedCheck(s.key)) return
    setChecking(true)
    checkSource(s, ctx.runtimeMin).then((c) => { setCheck(c); setTick((t) => t + 1) })
      .catch((e) => setCheck({ verdict: 'ATENCAO', headline: 'Não deu para testar', issues: [(e as Error).message], notes: [] }))
      .finally(() => setChecking(false))
  }

  if (picked) {
    return (
      <Sheet title={ctx.title} subtitle={ctx.label} onClose={onClose}>
        <p className="mb-3 line-clamp-3 break-words text-xs text-muted"><b className="text-fg">{picked.addon}</b> · {picked.description || picked.name}</p>
        {picked.kind === 'TORRENT' ? (
          <div className="rounded-2xl border border-amber-500/40 bg-amber-500/10 p-4 text-[13px]">
            Esta fonte é um torrent. O app toca só links diretos: configure um serviço debrid (Real-Debrid, TorBox…) no site do addon e cole o link novo na aba Addons. Veja o Guia.
          </div>
        ) : checking ? (
          <div className="flex items-center gap-3 rounded-2xl border border-line/60 bg-surface p-4">
            <Loader2 size={22} className="shrink-0 animate-spin text-accent-400" />
            <div><p className="font-semibold">Testando a fonte…</p><p className="text-xs text-muted">Velocidade, estabilidade e a resolução real do vídeo. Leva poucos segundos; dá para assistir sem esperar.</p></div>
          </div>
        ) : check && <CheckPanel c={check} />}
        <div className="mt-4 flex gap-2">
          <button className={btn + ' flex-1 py-3.5 text-base'} disabled={picked.kind !== 'HTTP' || starting || check?.verdict === 'OFFLINE'} onClick={() => start(picked)}>
            {starting ? <Loader2 size={18} className="animate-spin" /> : <Play size={18} className="fill-current" />}
            {starting ? 'Abrindo…' : check?.verdict === 'INSTAVEL' ? 'Assistir mesmo assim' : checking ? 'Assistir agora' : 'Assistir'}
          </button>
          <button className={btnGhost} onClick={() => { setPicked(undefined); setCheck(undefined) }}>Outra fonte</button>
        </div>
      </Sheet>
    )
  }

  return (
    <Sheet title={ctx.title} subtitle={ctx.label} onClose={onClose} tall>
      {addons.length === 0 ? (
        <div className="rounded-2xl border border-line/60 bg-surface p-4 text-sm">
          <p className="flex items-center gap-2 font-semibold"><Puzzle size={16} className="text-accent-400" />Nenhum addon de fontes instalado</p>
          <p className="mt-1 text-muted">Os episódios vêm dos addons. Instale um na aba Addons (há sugestões prontas).</p>
          <Link to="/addons" onClick={onClose} className={btn + ' mt-3'}>Ir para Addons</Link>
        </div>
      ) : (
        <>
          <div className="no-scrollbar -mx-5 mb-3 flex gap-1.5 overflow-x-auto px-5">
            <Chip on={filter === 'all' && !addonF} onClick={() => { setFilter('all'); setAddonF(undefined) }}>Todas ({playable.length})</Chip>
            <Chip on={filter === 'ptbr'} onClick={() => setFilter(filter === 'ptbr' ? 'all' : 'ptbr')}>PT-BR</Chip>
            <Chip on={filter === 'hd'} onClick={() => setFilter(filter === 'hd' ? 'all' : 'hd')}>1080p ou mais</Chip>
            {addonNames.map((n) => <Chip key={n} on={addonF === n} onClick={() => setAddonF(addonF === n ? undefined : n)}>{n}</Chip>)}
          </div>
          {pending.length > 0 && (
            <p className="mb-3 flex items-center gap-2 text-xs text-muted"><Loader2 size={13} className="animate-spin" />Consultando: {pending.map((a) => a.manifest.name).join(', ')}</p>
          )}
          {autoAddon && !autoDone.current && <Spinner label="Abrindo o próximo episódio…" />}
          {shown.length > 0 ? <ul className="space-y-2">{shown.map((s) => <SourceRow key={s.key} s={s} check={cachedCheck(s.key)} onPick={() => pick(s)} />)}</ul>
            : pending.length === 0 && (
              <div className="rounded-2xl border border-line/60 bg-surface p-4 text-sm text-muted">
                {playable.length ? 'Nenhuma fonte com esse filtro.' : 'Os addons não encontraram fontes para este episódio.'}
                {!playable.length && <p className="mt-2 text-xs">Tente outro episódio, ou adicione mais addons. Lançamentos novos podem levar algumas horas para aparecer.</p>}
              </div>
            )}
          {hidden > 0 && !settings.showTorrents && <p className="mt-3 text-xs text-muted">{hidden} {hidden === 1 ? 'fonte de torrent oculta' : 'fontes de torrent ocultas'}: só tocam com debrid (veja o Guia).</p>}
          {errors.length > 0 && <p className="mt-2 flex items-start gap-1.5 text-xs text-amber-500"><AlertTriangle size={13} className="mt-0.5 shrink-0" />Fora do ar agora: {errors.map((e) => e.addon.manifest.name).join(', ')}</p>}
          {pending.length === 0 && (
            <button className={btnGhost + ' mt-4 w-full'} onClick={() => { setResults({}); for (const a of addons) streamsFor(a, lookup).then((r) => setResults((m) => ({ ...m, [a.url]: r }))) }}>
              <RefreshCw size={15} />Consultar de novo
            </button>
          )}
          <p className="mt-4 text-[11px] text-muted">Toque numa fonte: o app testa a velocidade e a resolução real antes de tocar.</p>
        </>
      )}
    </Sheet>
  )
}

export const lastAddon = (ref: string) => load<string | null>(LAST_ADDON(ref), null)
