import { useRef, useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { CheckCircle2, Loader2, Play, Search, Users } from 'lucide-react'
import { api, fmtBytes, type Download, type WatchFile, type WatchStatus } from '../api'
import type { EpisodeKey } from '../lib/addons'
import { Bar, btnGhost, input, Notice } from './ui'

const epLabel = (f: WatchFile) =>
  f.episode != null ? (f.season != null ? `T${f.season} · E${f.episode}` : `Episódio ${f.episode}`) : null

/** Lista de vídeos do torrent para escolher qual assistir. */
function FilePicker({ files, current, onPick }: { files: WatchFile[]; current?: number | null; onPick: (i: number) => void }) {
  const [q, setQ] = useState('')
  const shown = useMemo(() => files.filter((f) => f.name.toLowerCase().includes(q.toLowerCase())), [files, q])
  return (
    <div>
      {files.length > 8 && (
        <div className="relative mb-2">
          <Search size={14} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-zinc-500" />
          <input className={input + ' !pl-8'} placeholder="Filtrar pelo nome" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Filtrar episódios" />
        </div>
      )}
      <ul className="max-h-[50vh] space-y-1 overflow-y-auto pr-1">
        {shown.map((f) => {
          const short = f.name.split('/').pop() ?? f.name
          const label = epLabel(f)
          return (
            <li key={f.index}>
              <button type="button" onClick={() => onPick(f.index)}
                className={`flex w-full items-center gap-3 rounded-lg px-3 py-2 text-left text-sm transition hover:bg-white/10 ${current === f.index ? 'bg-accent-600/20 ring-1 ring-accent-500/50' : 'bg-surface2/40'}`}>
                <Play size={14} className="shrink-0 text-accent-400" />
                <span className="min-w-0 flex-1">
                  {label && <span className="mr-2 font-semibold">{label}</span>}
                  <span className="block truncate text-xs text-zinc-400" title={f.name}>{short}</span>
                </span>
                <span className="shrink-0 text-xs text-zinc-500">{fmtBytes(f.size)}</span>
                {f.progress >= 1 && <CheckCircle2 size={14} className="shrink-0 text-emerald-400" aria-label="Já baixado" />}
              </button>
            </li>
          )
        })}
      </ul>
    </div>
  )
}

/**
 * Velocidade do torrent comparada à do vídeo (tamanho ÷ duração): diz se vai tocar sem parar depois que abrir.
 * Sem a duração, avalia só pelas fontes conectadas.
 */
function SpeedHealth({ st, runtimeMin }: { st: WatchStatus; runtimeMin?: number | null }) {
  const need = runtimeMin && st.fileSize > 0 ? (st.fileSize * 8) / (runtimeMin * 60) / 1e6 : null
  const have = (st.dlSpeed * 8) / 1e6
  const fmt = (v: number) => v.toFixed(1).replace('.', ',') + ' Mb/s'
  let tone: 'ok' | 'warn' | 'bad'
  let text: string
  if (need) {
    const r = have / need
    tone = r >= 1.5 ? 'ok' : r >= 1 ? 'warn' : 'bad'
    text = r >= 1.5 ? `Fonte estável: ${fmt(have)} para um vídeo de ~${fmt(need)}.`
      : r >= 1 ? `Velocidade no limite (${fmt(have)} para ~${fmt(need)}): pode parar se cair.`
      : `Fonte instável: ${fmt(have)} e o vídeo precisa de ~${fmt(need)}. Deve parar para carregar; considere outra fonte.`
  } else {
    const seeds = st.seeds ?? 0
    tone = seeds >= 10 ? 'ok' : seeds >= 3 ? 'warn' : 'bad'
    text = seeds >= 10 ? `${seeds} fontes conectadas.` : seeds >= 3 ? `Poucas fontes conectadas (${seeds}).` : 'Quase nenhuma fonte conectada: deve ficar lento.'
  }
  const cls = tone === 'ok' ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-200' : tone === 'warn' ? 'border-amber-500/30 bg-amber-500/10 text-amber-200' : 'border-red-500/30 bg-red-500/10 text-red-200'
  return <p className={`rounded-lg border px-3 py-2 text-xs ${cls}`} role="status">{text}</p>
}

/**
 * Assistir sem guardar: acompanha o torrent até o começo do vídeo chegar e abre o player.
 * O vídeo é apagado alguns minutos depois que o player fecha; Cancelar apaga na hora.
 */
export default function TorrentWatch({ download, season, episode, fileIndex, runtimeMin, animeId, advertised, captions: given, onClose }: {
  download: Download; season?: number | null; episode?: number | null
  /** vídeo já conhecido (fontes de addons dizem qual arquivo do torrent é o episódio) */
  fileIndex?: number | null
  /** duração em minutos, para comparar a velocidade do torrent com a que o vídeo precisa */
  runtimeMin?: number | null
  /** anime do AniList: o player busca legendas externas dele */
  animeId?: string
  /** qualidade anunciada no release, mostrada no player ao lado da real */
  advertised?: string
  /** vídeo para buscar legendas (fontes de addons já sabem o id do IMDb/AniList) */
  captions?: EpisodeKey
  onClose: () => void
}) {
  const nav = useNavigate()
  const start = useRef(Date.now())
  const changedFile = useRef(false)
  const [file, setFile] = useState<number | null>(fileIndex ?? null)
  const [choosing, setChoosing] = useState(false)
  const [st, setSt] = useState<WatchStatus>()
  const [err, setErr] = useState<string>()

  useEffect(() => {
    let dead = false
    let timer: number | undefined
    const load = () => {
      const qs = new URLSearchParams()
      if (file != null) qs.set('file', String(file))
      else {
        if (season != null) qs.set('season', String(season))
        if (episode != null) qs.set('episode', String(episode))
      }
      api<WatchStatus>(`/downloads/${download.id}/watch?${qs}`)
        .then((s) => {
          if (dead) return
          setSt(s); setErr(undefined)
          if (s.phase === 'READY' && s.fileId) {
            const captions = changedFile.current ? undefined
              : given ?? (animeId ? { anime: animeId, ep: episode ?? 1, movie: episode == null } : undefined)
            onClose()
            nav(`/watch/${s.fileId}`, { state: { advertised, startedAt: start.current, captions } })
            return
          }
          if (s.phase === 'ERROR' || s.phase === 'CHOOSE') return
          if (s.fileIndex != null && file == null) { setFile(s.fileIndex); return } // fixa a escolha automática
          timer = window.setTimeout(load, s.phase === 'METADATA' ? 450 : 750)
        })
        .catch((e) => { if (!dead) { setErr((e as Error).message); timer = window.setTimeout(load, 2500) } })
    }
    load()
    return () => { dead = true; window.clearTimeout(timer) }
  }, [download.id, file]) // eslint-disable-line react-hooks/exhaustive-deps

  const [cancelling, setCancelling] = useState(false)
  const cancel = async () => {
    setCancelling(true)
    try { await api(`/downloads/${download.id}/watch`, { method: 'DELETE' }) } catch { /* é apagado sozinho depois */ }
    onClose()
  }
  const cancelBtn = <button className={btnGhost} disabled={cancelling} onClick={cancel}>{cancelling ? 'Cancelando…' : 'Cancelar'}</button>
  const pick = (i: number) => { changedFile.current = i !== fileIndex; setChoosing(false); setSt((s) => (s ? { ...s, phase: 'BUFFERING', buffered: 0 } : s)); setFile(i) }
  const peers = st && (st.seeds != null || st.peers != null) && (
    <span className="inline-flex items-center gap-1"><Users size={12} />{st.seeds ?? 0} fontes · {st.peers ?? 0} baixando</span>
  )

  if (st?.phase === 'ERROR') {
    return <div className="space-y-3"><Notice text={st.message ?? 'Não foi possível assistir este torrent.'} />{cancelBtn}</div>
  }
  if (st && (st.phase === 'CHOOSE' || choosing)) {
    return (
      <div>
        <p className="mb-3 text-sm text-zinc-300">Este torrent tem {st.files.length} vídeos. Escolha qual assistir: só ele é baixado agora, começando do início.</p>
        <FilePicker files={st.files} current={st.fileIndex} onPick={pick} />
        <div className="mt-3">{cancelBtn}</div>
      </div>
    )
  }
  const pct = st && st.needed > 0 ? Math.min(100, (st.buffered / st.needed) * 100) : 0
  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3">
        <Loader2 size={22} className="shrink-0 animate-spin text-accent-400" />
        <div className="min-w-0">
          <p className="font-semibold">{st?.phase === 'BUFFERING' ? 'Baixando o começo do vídeo…' : st?.message ?? 'Conectando ao torrent…'}</p>
          {st?.fileName && <p className="truncate text-xs text-zinc-400" title={st.fileName}>{st.fileName.split('/').pop()}</p>}
        </div>
      </div>
      {st?.phase === 'BUFFERING' && (
        <div>
          <Bar percent={pct} />
          <p className="mt-1 flex flex-wrap justify-between gap-2 text-xs text-zinc-400">
            <span>{fmtBytes(st.buffered)} de {fmtBytes(st.needed)} para começar · {fmtBytes(st.dlSpeed)}/s</span>
            {peers}
          </p>
        </div>
      )}
      {st?.phase === 'METADATA' && <p className="text-xs text-zinc-400">{peers || 'Procurando quem compartilha este torrent…'}</p>}
      {st?.phase === 'BUFFERING' && <SpeedHealth st={st} runtimeMin={runtimeMin} />}
      {st && st.seeds === 0 && st.dlSpeed === 0 && (
        <p className="text-xs text-amber-300">Nenhuma fonte conectada ainda. Se continuar assim, escolha outro release com mais seeders.</p>
      )}
      {err && <p className="text-xs text-red-400">{err}</p>}
      <p className="text-xs text-zinc-500">
        O player abre sozinho quando o começo do vídeo chegar. Nada fica salvo: o vídeo é apagado alguns minutos depois que você sair do player.
      </p>
      <div className="flex flex-wrap gap-2">
        {st && st.files.length > 1 && <button className={btnGhost} onClick={() => setChoosing(true)}>Escolher outro episódio</button>}
        {cancelBtn}
      </div>
    </div>
  )
}
