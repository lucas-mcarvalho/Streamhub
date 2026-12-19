import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { motion } from 'framer-motion'
import { AlertTriangle, AudioLines, ExternalLink, Loader2, Magnet, Play, Puzzle, RefreshCw, Server } from 'lucide-react'
import { fmtBytes, type AddonStream, type StreamCheck, type StreamsResult } from '../api'
import { btnGhost, input, Notice } from './ui'
import { StabilityBadge } from './StreamCheckView'
import StreamCheckModal, { type WatchContext } from './StreamCheckModal'

const RES_ORDER: Record<string, number> = { '4K': 4, '1440p': 3.5, '1080p': 3, '720p': 2, '480p': 1 }
const resRank = (r?: string) => (r ? RES_ORDER[r] ?? 0 : 0)
/** Na ordem recomendada o Full HD vem primeiro: 4K pesa 15–60 GB por filme e nem todo aparelho toca; depois 4K, depois 720p. */
const PREFERRED: Record<string, number> = { '1080p': 3, '1440p': 2.8, '4K': 2.6, '720p': 2, '480p': 1 }
const preferRank = (r?: string) => (r ? PREFERRED[r] ?? 0 : 0)
type Sort = 'best' | 'addon' | 'quality' | 'seeders'

// 🇵🇹 é a bandeira que o Torrentio usa para português; Comando, BluDV e Mico-Leão são sites brasileiros (lançamentos dual áudio)
const PT_BR = /pt[-_. ]?br|portugu[eê]s|portuguese|brazil|brasil|🇧🇷|🇵🇹|\blegendado\b|\bdublado\b|\bnacional\b|\bpob\b|\bbr\b|\bcomando\b|\bbludv\b|mico[- ]?le[aã]o/i
/** Áudio em português, pela leitura do servidor ("Dublado", "Áudio: Português", DUAL dos sites brasileiros...). */
export const isDub = (s: AddonStream) => s.audioHints.includes('Português')
/** A fonte diz ter áudio ou legenda em português do Brasil (no nome, na descrição ou nas faixas informadas). */
export const isPtBr = (s: AddonStream) =>
  PT_BR.test([s.name, s.description, s.filename, ...s.audioHints, ...s.subtitleHints].filter(Boolean).join(' '))

const VERDICT_SCORE = { ESTAVEL: 20, ATENCAO: 0, INSTAVEL: -60, OFFLINE: -300 } as const
/**
 * Ordem recomendada: a melhor qualidade primeiro, com Full HD na frente do 4K (a real, se a fonte já foi testada), depois PT-BR, fontes que tocam na
 * hora e torrents com mais gente compartilhando. Uma fonte reprovada no teste vai para o fim.
 */
function score(s: AddonStream, c?: StreamCheck) {
  let v = preferRank(c?.resolution ?? s.resolution) * 100
  if (isPtBr(s)) v += 40
  if (s.kind === 'HTTP') v += 15
  if (s.kind === 'TORRENT') v += s.seeders == null ? 0 : s.seeders >= 20 ? 15 : s.seeders >= 5 ? 5 : -40
  if (c) v += VERDICT_SCORE[c.verdict] + (c.issues.some((i) => /anuncia|pequeno demais|ampliado/.test(i)) ? -50 : 0)
  return v
}

function Pill({ children, cls = 'bg-white/10 text-zinc-300' }: { children: React.ReactNode; cls?: string }) {
  return <span className={`whitespace-nowrap rounded px-1.5 py-0.5 text-[11px] font-semibold ${cls}`}>{children}</span>
}

/**
 * Fontes dubladas que servem de áudio para o "Dublado sincronizado": só as diretas (tocam pelo servidor). Primeiro as de
 * addons de streaming (arquivos leves, só o áudio importa), depois as do Torrentio pelo serviço de nuvem, das menores
 * para as maiores (o servidor lê o arquivo inteiro para tirar o áudio).
 */
export function dubSources(streams: AddonStream[]): string[] {
  const heavy = (s: AddonStream) => (s.sizeBytes ? 1 : 0)
  return streams.filter((s) => s.kind === 'HTTP' && isDub(s))
    .sort((a, b) => heavy(a) - heavy(b) || (a.sizeBytes ?? 0) - (b.sizeBytes ?? 0))
    .slice(0, 4).map((s) => s.key)
}

function StreamRow({ s, check, onPick, onDub }: { s: AddonStream; check?: StreamCheck; onPick: () => void; onDub?: () => void }) {
  const first = (s.description ?? '').split('\n')
  const seedCls = s.seeders == null ? undefined : s.seeders >= 20 ? 'bg-emerald-500/20 text-emerald-300' : s.seeders >= 5 ? 'bg-amber-500/20 text-amber-300' : 'bg-red-500/20 text-red-300'
  return (
    <motion.li initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }}
      className="group flex items-start gap-3 rounded-xl border border-line bg-surface/50 p-3 transition hover:border-accent-500/50 hover:bg-surface2/60">
      <div className="grid w-16 shrink-0 place-items-center rounded-lg bg-black/40 py-2 text-center">
        <span className="font-display text-lg font-bold leading-none">{s.resolution === '?' ? 'SD?' : s.resolution}</span>
        {s.hdr && <span className="mt-1 text-[9px] font-bold uppercase text-fuchsia-300">{s.hdr === 'Dolby Vision' ? 'DV' : s.hdr}</span>}
      </div>
      <div className="min-w-0 flex-1">
        <p className="line-clamp-2 whitespace-pre-line break-words text-sm text-zinc-200" title={s.description}>{first.slice(0, 2).join('\n') || s.name}</p>
        <div className="mt-1.5 flex flex-wrap items-center gap-1.5">
          <Pill cls="bg-accent-500/15 text-accent-300">{s.addonName}</Pill>
          {isPtBr(s) && <Pill cls="bg-emerald-500/15 text-emerald-300">PT-BR</Pill>}
          {isDub(s) && <Pill cls="bg-sky-500/15 text-sky-300">Dublado</Pill>}
          {check && <StabilityBadge check={check} />}
          {s.kind === 'TORRENT' && <Pill><Magnet size={10} className="mr-0.5 inline" />Torrent</Pill>}
          {s.kind === 'HTTP' && <Pill><Server size={10} className="mr-0.5 inline" />Direto</Pill>}
          {s.kind === 'EXTERNAL' && <Pill><ExternalLink size={10} className="mr-0.5 inline" />Externo</Pill>}
          {s.sizeBytes ? <Pill>{fmtBytes(s.sizeBytes)}</Pill> : null}
          {s.seeders != null && <Pill cls={seedCls}>{s.seeders} seeders</Pill>}
          {s.codec && <Pill>{s.codec}</Pill>}
          {s.source && <Pill>{s.source}</Pill>}
          {[...s.audioHints.filter((h) => h !== 'Português'), ...s.subtitleHints].slice(0, 3).map((h) => <Pill key={h}>{h}</Pill>)}
        </div>
      </div>
      <div className="flex shrink-0 flex-col items-stretch gap-1.5 self-center">
        <motion.button whileHover={{ scale: 1.05 }} whileTap={{ scale: 0.92 }} onClick={onPick}
          title="Testa a fonte (estabilidade e qualidade) antes de tocar"
          className="inline-flex items-center justify-center gap-1.5 rounded-lg bg-accent-600/90 px-3 py-2 text-xs font-bold text-white shadow-md shadow-accent-600/20 transition hover:bg-accent-500">
          <Play size={14} />Assistir
        </motion.button>
        {onDub && (
          <motion.button whileHover={{ scale: 1.05 }} whileTap={{ scale: 0.92 }} onClick={onDub}
            title="A imagem desta fonte com o áudio em português de uma fonte dublada, sincronizado pelo servidor"
            className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-sky-400/40 bg-sky-500/10 px-3 py-1.5 text-[11px] font-bold text-sky-200 transition hover:bg-sky-500/25">
            <AudioLines size={13} />Dublado sync
          </motion.button>
        )}
      </div>
    </motion.li>
  )
}

/** Lista de fontes dos addons para um vídeo, com filtros e a verificação antes de tocar. */
/**
 * Lista de fontes dos addons para um vídeo, com filtros e a verificação antes de tocar. {@code pending}: addons que
 * ainda não responderam (as fontes dos outros já aparecem).
 */
export default function AddonStreams({ result, pending = [], error, ctx, onReload }: {
  result?: StreamsResult; pending?: string[]; error?: string | null; ctx: WatchContext; onReload?: () => void
}) {
  const [addon, setAddon] = useState<number | 'all'>('all')
  const [res, setRes] = useState('')
  const [kind, setKind] = useState<'' | 'HTTP' | 'TORRENT'>('')
  const [ptbr, setPtbr] = useState(false)
  const [dub, setDub] = useState(false)
  const [text, setText] = useState('')
  const [sort, setSort] = useState<Sort>('best')
  const [picked, setPicked] = useState<AddonStream>()
  // escolhida com "Dublado sincronizado": o áudio vem destas fontes dubladas
  const [dubbing, setDubbing] = useState<string[]>()
  const [showErr, setShowErr] = useState(false)
  // resultado dos testes já feitos (o selo aparece na fonte e a ordem recomendada usa a qualidade real)
  const [checks, setChecks] = useState<Record<string, StreamCheck>>({})

  const streams = result?.streams ?? []
  const dubKeys = useMemo(() => dubSources(streams), [streams])
  const addons = useMemo(() => [...new Map(streams.map((s) => [s.addonId, s.addonName])).entries()], [streams])
  const shown = useMemo(() => {
    const words = text.trim().toLowerCase().split(/\s+/).filter(Boolean)
    const l = streams.filter((s) => (addon === 'all' || s.addonId === addon) && (!res || (res === 'outros' ? !RES_ORDER[s.resolution] || s.resolution === '480p' : s.resolution === res))
      && (!kind || s.kind === kind) && (!ptbr || isPtBr(s)) && (!dub || isDub(s))
      && (!words.length || words.every((w) => [s.name, s.description, s.filename, s.addonName, ...s.audioHints, ...s.subtitleHints].join(' ').toLowerCase().includes(w))))
    if (sort === 'best') return [...l].sort((a, b) => score(b, checks[b.key]) - score(a, checks[a.key]) || (b.sizeBytes ?? 0) - (a.sizeBytes ?? 0))
    if (sort === 'quality') return [...l].sort((a, b) => resRank(b.resolution) - resRank(a.resolution) || (b.sizeBytes ?? 0) - (a.sizeBytes ?? 0))
    if (sort === 'seeders') return [...l].sort((a, b) => (b.seeders ?? -1) - (a.seeders ?? -1))
    return l
  }, [streams, addon, res, kind, ptbr, dub, text, sort, checks])

  const waiting = pending.length > 0 && (
    <div className="mb-3 flex items-center gap-2 text-xs text-zinc-400"><Loader2 size={14} className="animate-spin" />
      Ainda consultando: {pending.join(', ')}</div>
  )
  if (error) return <Notice text={error} />
  if (!result) return waiting || null
  if (result.addons === 0 && !pending.length) {
    return (
      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-line bg-surface/50 p-4 text-sm text-zinc-300">
        <Puzzle size={18} className="text-accent-400" />
        Nenhum addon instalado oferece fontes para este título.
        <Link to="/addons?aba=descobrir" className="font-semibold text-accent-400 hover:underline">Descobrir addons</Link>
      </div>
    )
  }
  const chip = (on: boolean) => `rounded-full px-3 py-1 text-xs font-semibold transition ${on ? 'bg-accent-600 text-white' : 'bg-surface2/70 text-zinc-300 hover:bg-surface2'}`
  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center gap-1.5">
        <button className={chip(addon === 'all')} onClick={() => setAddon('all')}>Todos ({streams.length})</button>
        {addons.map(([id, name]) => <button key={id} className={chip(addon === id)} onClick={() => setAddon(id)}>{name} ({streams.filter((s) => s.addonId === id).length})</button>)}
        <span className="mx-1 h-4 w-px bg-line" />
        {['4K', '1080p', '720p', 'outros'].map((r) => <button key={r} className={chip(res === r)} onClick={() => setRes(res === r ? '' : r)}>{r === 'outros' ? 'SD/outros' : r}</button>)}
        <span className="mx-1 h-4 w-px bg-line" />
        <button className={chip(kind === 'HTTP')} onClick={() => setKind(kind === 'HTTP' ? '' : 'HTTP')} title="Tocam na hora, pelo servidor">Diretas</button>
        <button className={chip(kind === 'TORRENT')} onClick={() => setKind(kind === 'TORRENT' ? '' : 'TORRENT')} title="Baixam em ordem pelo qBittorrent enquanto tocam">Torrents</button>
        <button className={chip(ptbr)} onClick={() => setPtbr(!ptbr)} title="Fontes que dizem ter áudio ou legenda em português do Brasil. As outras também servem: o player busca legenda PT-BR sozinho.">PT-BR</button>
        <button className={chip(dub)} onClick={() => setDub(!dub)} title="Só as fontes com áudio em português: dubladas ou DUAL (português e inglês)">Dublado ({streams.filter(isDub).length})</button>
        <select className="ml-auto rounded-lg border border-line bg-surface2/60 px-2 py-1 text-xs" value={sort} onChange={(e) => setSort(e.target.value as Sort)} aria-label="Ordenar fontes">
          <option value="best">Recomendadas</option><option value="quality">Melhor qualidade</option><option value="seeders">Mais seeders</option><option value="addon">Ordem dos addons</option>
        </select>
        {onReload && <button className={btnGhost + ' !px-2 !py-1 text-xs'} onClick={onReload} title="Consultar de novo"><RefreshCw size={13} /></button>}
      </div>
      <input className={input + ' mb-3 !py-1.5 text-sm'} value={text} onChange={(e) => setText(e.target.value)}
        placeholder="Filtrar: PT-BR, Dub, Leg, HEVC, nome do grupo…" aria-label="Filtrar fontes pelo texto" />
      {waiting}
      {result.errors.length > 0 && (
        <button onClick={() => setShowErr(!showErr)} className="mb-2 flex items-center gap-1.5 text-xs text-amber-300 hover:underline">
          <AlertTriangle size={13} />{result.errors.length === 1 ? '1 addon falhou' : `${result.errors.length} addons falharam`}
        </button>
      )}
      {showErr && <ul className="mb-3 space-y-0.5 text-xs text-zinc-400">{result.errors.map((e) => <li key={e.addon}><b>{e.addon}</b>: {e.message}</li>)}</ul>}
      {shown.length === 0 ? <p className="text-sm text-zinc-500">{streams.length === 0 ? (pending.length ? 'Nenhuma fonte ainda…' : 'Os addons não encontraram fontes para este vídeo.') : 'Nenhuma fonte com esses filtros.'}</p> : (
        <ul className="space-y-2">{shown.map((s) => <StreamRow key={s.key} s={s} check={checks[s.key]} onPick={() => { setDubbing(undefined); setPicked(s) }}
          onDub={s.kind === 'HTTP' && !isDub(s) && dubKeys.length > 0 ? () => { setDubbing(dubKeys); setPicked(s) } : undefined} />)}</ul>
      )}
      <p className="mt-3 text-xs text-zinc-500">Ao clicar em Assistir, o StreamHub testa a fonte (velocidade, estabilidade) e mostra a qualidade real do vídeo antes de tocar. Use apenas conteúdo que você tem autorização para assistir.</p>
      {picked && <StreamCheckModal stream={picked} ctx={ctx} dubKeys={dubbing} onClose={() => setPicked(undefined)}
        onChecked={(c) => setChecks((m) => ({ ...m, [picked.key]: c }))} />}
    </div>
  )
}
