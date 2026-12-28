import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { AudioLines, Play, X } from 'lucide-react'
import { api, fmtBytes } from '../api'
import { dubStep, running, type DubExport } from '../lib/dubbed'
import { useToast } from './Toast'
import { Bar, btnGhost } from './ui'

/** Episódios dublados que o servidor está preparando (ou preparou), na página de Downloads. */
export default function DubExports() {
  const toast = useToast()
  const [list, setList] = useState<DubExport[]>([])
  const load = useCallback(() => api<DubExport[]>('/addons/dubbed').then(setList).catch(() => undefined), [])
  const active = list.some(running)
  useEffect(() => {
    load()
    const id = window.setInterval(load, active ? 1500 : 10_000)
    return () => clearInterval(id)
  }, [load, active])
  const remove = async (d: DubExport) => {
    if (running(d) && !confirm('Cancelar a preparação deste episódio?')) return
    try { await api(`/addons/dubbed/${d.id}`, { method: 'DELETE' }); load() } catch (e) { toast((e as Error).message, 'err') }
  }
  if (!list.length) return null
  return (
    <section className="mb-6">
      <h2 className="mb-2 flex items-center gap-2 font-semibold"><AudioLines size={17} className="text-sky-300" />Episódios com dublagem</h2>
      <div className="space-y-3">
        {list.map((d) => (
          <div key={d.id} className="glass rounded-2xl p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="min-w-0">
                <div className="truncate font-medium">{d.title}</div>
                <div className="text-xs text-zinc-400">{d.destination}</div>
              </div>
              <span className={`rounded px-2 py-0.5 text-xs ${d.state === 'FAILED' ? 'bg-red-800' : d.state === 'DONE' ? 'bg-emerald-800' : 'bg-zinc-700'}`}>{dubStep[d.state]}</span>
            </div>
            {running(d) && <div className="my-3"><Bar percent={d.progress * 100} /></div>}
            <div className="mt-2 flex flex-wrap items-center justify-between gap-2 text-xs text-zinc-400">
              <span className={d.state === 'FAILED' ? 'text-red-300' : ''}>{d.message}
                {d.state === 'DOWNLOADING' && d.downloaded > 0 ? ` ${fmtBytes(d.downloaded)}${d.size > 0 ? ' de ' + fmtBytes(d.size) : ''}` : ''}</span>
              <span className="flex gap-2">
                {d.state === 'DONE' && d.libraryId && <Link to={`/watch/${d.libraryId}`} className="inline-flex items-center gap-1.5 rounded-lg bg-accent-600 px-3 py-1.5 text-sm font-semibold"><Play size={14} fill="white" />Assistir</Link>}
                <button className={btnGhost} onClick={() => remove(d)}><X size={14} />{running(d) ? 'Cancelar' : 'Tirar da lista'}</button>
              </span>
            </div>
          </div>
        ))}
      </div>
    </section>
  )
}
