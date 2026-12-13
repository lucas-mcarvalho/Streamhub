import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Download, Loader2, RefreshCw, Search, Trash2 } from 'lucide-react'
import { api, type SubtitleApplied, type SubtitleSearch } from '../api'

/**
 * Busca de legendas em português nos addons de legenda, dentro do menu do player. Ao escolher, o servidor baixa,
 * converte e sincroniza com a legenda embutida no vídeo.
 */
export default function SubtitleFinder({ fileId, initial, hasDownloaded, onApplied, onRemoved }: {
  fileId: string
  initial?: SubtitleSearch
  hasDownloaded: boolean
  onApplied: (a: SubtitleApplied) => void
  onRemoved: () => void
}) {
  const [result, setResult] = useState<SubtitleSearch | undefined>(initial)
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string>()
  const [applying, setApplying] = useState<string>()
  const [msg, setMsg] = useState<string>()

  const search = async (refresh = false) => {
    setBusy(true); setErr(undefined); setMsg(undefined)
    try { setResult(await api<SubtitleSearch>(`/library/${fileId}/subtitles/search${refresh ? '?refresh=true' : ''}`)) }
    catch (e) { setErr((e as Error).message) } finally { setBusy(false) }
  }

  const apply = async (key: string) => {
    setApplying(key); setErr(undefined); setMsg(undefined)
    try {
      const a = await api<SubtitleApplied>(`/library/${fileId}/subtitles`, { method: 'POST', json: { key } })
      setMsg(a.message)
      onApplied(a)
    } catch (e) { setErr((e as Error).message) } finally { setApplying(undefined) }
  }

  const removeAll = async () => {
    try { await api(`/library/${fileId}/subtitles`, { method: 'DELETE' }); setMsg('Legendas baixadas removidas.'); onRemoved() }
    catch (e) { setErr((e as Error).message) }
  }

  return (
    <div className="mt-2 space-y-2 border-t border-white/10 px-3 py-3">
      <div className="flex items-center justify-between gap-2">
        <span className="font-semibold">Legendas em português</span>
        {result && <button onClick={() => search(true)} disabled={busy} title="Buscar de novo" className="rounded p-1 text-zinc-400 hover:bg-white/10 hover:text-white"><RefreshCw size={14} className={busy ? 'animate-spin' : ''} /></button>}
      </div>
      {!result && (
        <button onClick={() => search()} disabled={busy} className="flex w-full items-center justify-center gap-2 rounded-lg bg-accent-600 px-3 py-2 font-semibold hover:bg-accent-500 disabled:opacity-60">
          {busy ? <Loader2 size={16} className="animate-spin" /> : <Search size={16} />}Buscar legendas em português
        </button>
      )}
      {result && (
        <>
          {result.episode && <p className="text-xs text-zinc-400">{result.title} · {result.episode}</p>}
          {result.candidates.length > 0 && (
            <div className="max-h-56 space-y-1 overflow-y-auto">
              {result.candidates.map((c, i) => (
                <button key={c.key} onClick={() => apply(c.key)} disabled={!!applying}
                  className="flex w-full items-center gap-2 rounded-lg bg-white/5 px-2.5 py-2 text-left hover:bg-white/10 disabled:opacity-50">
                  {applying === c.key ? <Loader2 size={15} className="shrink-0 animate-spin" /> : <Download size={15} className="shrink-0 text-accent-400" />}
                  <span className="min-w-0 flex-1">
                    <span className="block text-[13px]">{c.language}
                      {c.sameRelease && <span title="Feita para a mesma versão deste vídeo: costuma vir no tempo certo" className="ml-1.5 rounded bg-emerald-500/20 px-1 text-[10px] font-bold text-emerald-300">MESMA VERSÃO</span>}
                      {i === 0 && !c.sameRelease && <span className="ml-1.5 rounded bg-white/10 px-1 text-[10px] font-bold text-zinc-300">1ª OPÇÃO</span>}</span>
                    <span className="block truncate text-[11px] text-zinc-400" title={c.release ?? undefined}>{c.source}{c.release ? ` · ${c.release}` : ` · opção ${i + 1}`}</span>
                  </span>
                </button>
              ))}
            </div>
          )}
          {applying && <p className="text-xs text-zinc-300">Baixando e sincronizando com a legenda do vídeo…</p>}
          {result.note && <p className="text-xs text-zinc-400">{result.note}</p>}
          {result.addons.length === 0 && <Link to="/addons?aba=descobrir" className="text-xs text-accent-400 hover:underline">Abrir Addons &gt; Descobrir</Link>}
          {result.failed.length > 0 && <p className="text-xs text-amber-300">Não responderam: {result.failed.join(', ')}.</p>}
        </>
      )}
      {msg && <p className="rounded-lg bg-emerald-500/10 px-2.5 py-2 text-xs text-emerald-200">{msg}</p>}
      {err && <p className="rounded-lg bg-red-500/10 px-2.5 py-2 text-xs text-red-300">{err}</p>}
      {hasDownloaded && (
        <button onClick={removeAll} className="flex items-center gap-1 text-xs text-zinc-400 hover:text-red-300"><Trash2 size={12} />Remover legendas baixadas</button>
      )}
      <p className="text-[11px] leading-snug text-zinc-500">Vêm dos addons de legenda instalados (OpenSubtitles, SubDL, SubSource…). O StreamHub acerta o tempo comparando com a legenda em inglês do vídeo.</p>
    </div>
  )
}
