import { forwardRef, useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { AnimatePresence, motion } from 'framer-motion'
import { CheckCircle2, ExternalLink, Film, HardDrive, LayoutGrid, Play, Search, Trash2, X } from 'lucide-react'
import { SPRING, TIME } from '../lib/motion'
import { api, fmtBytes, genrePt, progressOf, type CatalogItem, type GuideEpisode, type LibraryFile } from '../api'
import ContinueRow from '../components/ContinueRow'
import { useProgressSync } from '../lib/progress'
import { qualitiesOf } from '../lib/versions'
import { fmtTime, resumeLabel, resumeOf } from '../lib/resume'
import { useToast } from '../components/Toast'
import { Bar, Chip, PageTitle, PosterSkeleton, Score, Spinner } from '../components/ui'
import { useAsync } from '../hooks'

type Scope = 'all' | 'cinema' | 'anime'
const SCOPES: [Scope, string][] = [['all', 'Tudo'], ['cinema', 'Filmes e Séries'], ['anime', 'Animes']]

type Group = { key: string; name: string; kind: string; files: LibraryFile[]; size: number; modified: number }
type Meta = CatalogItem | null | undefined

const SORTS: [string, string][] = [['recent', 'Recentes'], ['az', 'A–Z'], ['size', 'Tamanho'], ['score', 'Nota']]

function useMetas(groups: Group[]) {
  const [metas, setMetas] = useState<Record<string, Meta>>({})
  const sig = groups.map((g) => g.key).join('§')
  useEffect(() => {
    groups.forEach((g) => {
      if (g.key in metas) return
      api<CatalogItem | undefined>(`/catalog/match?title=${encodeURIComponent(g.name)}&kind=${g.kind}`)
        .then((m) => setMetas((p) => ({ ...p, [g.key]: m ?? null })))
        .catch(() => setMetas((p) => ({ ...p, [g.key]: null })))
    })
  }, [sig]) // eslint-disable-line react-hooks/exhaustive-deps
  return metas
}

type LibraryCardProps = { g: Group; meta: Meta; index: number; onOpen: () => void; onDelete: () => void }
const LibraryCard = forwardRef<HTMLDivElement, LibraryCardProps>(function LibraryCard({ g, meta, index, onOpen, onDelete }, ref) {
  const anime = meta?.kind === 'ANIME' || g.kind === 'ANIME'
  const watched = g.files.filter((f) => progressOf(f.id).done).length
  const genres = (meta?.genres ?? []).map((x) => (anime ? genrePt(x) : x)).slice(0, 2)
  const resume = resumeOf(g.files)
  return (
    <motion.div ref={ref} layout="position" exit={{ opacity: 0, transition: { duration: TIME.still } }} role="button" tabIndex={0} onClick={onOpen} onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onOpen() } }}
      className="group w-full cursor-pointer text-left" initial={{ opacity: 0, y: 24 }} animate={{ opacity: 1, y: 0 }}
      transition={{ delay: Math.min(index, 12) * 0.04, layout: SPRING.sort }} whileHover={{ y: -8, transition: { duration: TIME.screen } }} whileTap={{ scale: 0.97 }}>
      <div className={`relative aspect-[2/3] overflow-hidden bg-surface2 shadow-lg ring-1 ring-white/5 transition duration-300 group-hover:shadow-2xl group-hover:shadow-accent-500/30 group-hover:ring-accent-500/60 ${anime ? 'rounded-2xl' : 'rounded-lg'}`}>
        {meta?.posterUrl ? <img src={meta.posterUrl} alt={g.name} className="h-full w-full object-cover transition duration-500 group-hover:scale-110" />
          : <div className="grid h-full place-items-center bg-gradient-to-br from-accent-700/40 to-surface2 p-4 text-center"><Film size={32} className="mb-2 text-accent-400" />{meta === undefined ? '' : g.name}</div>}
        <div className="absolute left-2 top-2"><Score value={meta?.rating} /></div>
        <span className="absolute right-2 top-2 rounded-full bg-black/70 px-2 py-0.5 text-[11px] font-bold backdrop-blur">{g.files.length} {g.files.length > 1 ? 'eps' : 'arquivo'}</span>
        {/* com mouse, o botão do meio já toca de onde parou; no toque, o cartão abre os detalhes, que têm o mesmo botão */}
        <div className="pointer-events-none absolute inset-0 grid place-items-center bg-black/50 opacity-0 transition group-hover:opacity-100 group-focus:opacity-100">
          {resume ? (
            <Link to={`/watch/${resume.file.id}`} onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.stopPropagation()} title={resumeLabel(resume)} aria-label={resumeLabel(resume)}
              className="flex flex-col items-center gap-2 [@media(hover:hover)]:pointer-events-auto">
              <span className="grid h-14 w-14 place-items-center rounded-full bg-accent-600 shadow-xl transition hover:scale-110 hover:bg-accent-500"><Play size={24} fill="white" /></span>
              <span className="rounded-full bg-black/70 px-2.5 py-0.5 text-[11px] font-bold backdrop-blur">{resumeLabel(resume)}</span>
            </Link>
          ) : <span className="grid h-14 w-14 place-items-center rounded-full bg-accent-600 shadow-xl"><Play size={24} fill="white" /></span>}
        </div>
        {watched > 0 && <span className="absolute bottom-2 left-2 flex items-center gap-1 rounded-full bg-emerald-500/90 px-2 py-0.5 text-[11px] font-bold text-black"><CheckCircle2 size={12} />{watched}/{g.files.length}</span>}
        <button title="Apagar do disco" onClick={(e) => { e.stopPropagation(); onDelete() }}
          className="absolute bottom-2 right-2 grid h-8 w-8 place-items-center rounded-full bg-black/70 text-zinc-300 opacity-0 backdrop-blur transition hover:bg-red-600 hover:text-white focus:opacity-100 group-hover:opacity-100 max-md:opacity-100"><Trash2 size={15} /></button>
      </div>
      <div className="mt-2.5 truncate text-sm font-semibold transition group-hover:text-accent-400">{meta?.title ?? g.name}</div>
      <div className="truncate text-xs text-zinc-400">{[meta?.year, ...genres, fmtBytes(g.size)].filter(Boolean).join(' · ')}</div>
    </motion.div>
  )
})

function Detail({ g, meta, onClose, onChanged }: { g: Group; meta: Meta; onClose: () => void; onChanged: () => void }) {
  const toast = useToast()
  const anime = meta?.kind === 'ANIME' || g.kind === 'ANIME'
  // títulos, descrições e imagens dos episódios (TMDB); sem eles a lista continua só com os arquivos
  const guide = useAsync(() => (g.kind === 'MOVIE' ? Promise.resolve([] as GuideEpisode[]) : api<GuideEpisode[]>(`/catalog/episode-guide?title=${encodeURIComponent(g.name)}&kind=${g.kind}`)), [g.key])
  const guideOf = (f: LibraryFile) => (f.episode == null ? undefined
    : guide.data?.find((e) => (f.season != null ? e.season === f.season && e.number === f.episode : e.absolute === f.episode)))
  const seasons = useMemo(() => {
    const m = new Map<string, LibraryFile[]>()
    g.files.forEach((f) => { const k = f.season != null ? `Temporada ${f.season}` : f.episode != null ? 'Episódios' : 'Arquivos'; m.set(k, [...(m.get(k) ?? []), f]) })
    return [...m.entries()]
  }, [g])
  const remove = async (ids: string[], what: string) => {
    if (!confirm(`Apagar ${what} do disco? Esta ação não pode ser desfeita.`)) return
    try { await api('/library/delete', { method: 'POST', json: { ids } }); toast('Arquivo(s) apagado(s)'); onChanged(); if (ids.length === g.files.length) onClose() }
    catch (e) { toast((e as Error).message, 'err') }
  }
  const genres = (meta?.genres ?? []).map((x) => (anime ? genrePt(x) : x))
  // andamento do título: episódios vistos até o fim contam inteiros, e o que está pela metade conta a sua parte
  const episodes = g.files.filter((f) => f.episode != null)
  const counted = episodes.length > 1 ? episodes : g.files
  const watched = counted.filter((f) => progressOf(f.id).done).length
  const resume = resumeOf(g.files)
  const overall = counted.reduce((sum, f) => { const p = progressOf(f.id); return sum + (p.done ? 1 : p.ratio) }, 0) / counted.length
  return (
    <motion.div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm sm:p-6" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} onClick={onClose}>
      {/* janela no meio da tela; no celular ocupa a tela inteira */}
      <motion.aside role="dialog" aria-modal="true" className="h-full w-full max-w-4xl overflow-y-auto bg-canvas shadow-2xl ring-1 ring-line sm:h-auto sm:max-h-full sm:rounded-2xl"
        initial={{ opacity: 0, scale: 0.94, y: 24 }} animate={{ opacity: 1, scale: 1, y: 0 }} exit={{ opacity: 0, scale: 0.94, y: 24 }}
        transition={{ type: 'spring', damping: 30, stiffness: 320 }} onClick={(e) => e.stopPropagation()}>
        <div className="relative h-60">
          {(meta?.backdropUrl || meta?.posterUrl) && <img src={meta.backdropUrl ?? meta.posterUrl} alt="" className="h-full w-full object-cover opacity-70" />}
          <div className="absolute inset-0 bg-gradient-to-t from-canvas to-transparent" />
          <button onClick={onClose} className="absolute right-4 top-4 rounded-full bg-black/60 p-2 backdrop-blur transition hover:bg-accent-600"><X size={18} /></button>
          <div className="absolute bottom-4 left-6 right-6">
            <h2 className="font-display text-4xl font-bold tracking-wide">{meta?.title ?? g.name}</h2>
            <div className="mt-2 flex flex-wrap items-center gap-2"><Score value={meta?.rating} big />{genres.slice(0, 4).map((x) => <Chip key={x}>{x}</Chip>)}
              {qualitiesOf(g.files).map((x) => <span key={x} title="Qualidade dos arquivos" className="rounded-md border border-white/40 bg-black/40 px-2 py-0.5 text-xs font-bold backdrop-blur">{x}</span>)}</div>
          </div>
        </div>
        <div className="px-6 pb-10">
          {meta?.overview && <p className="mb-5 line-clamp-4 text-sm leading-relaxed text-zinc-300">{meta.overview}</p>}
          <div className="mb-6 flex flex-wrap gap-3">
            {resume && (
              <Link to={`/watch/${resume.file.id}`} className="inline-flex items-center gap-2 rounded-lg bg-accent-600 px-4 py-1.5 text-sm font-semibold text-white hover:bg-accent-500">
                <Play size={14} fill="white" />{resumeLabel(resume)}{resume.mode === 'continue' && <span className="font-normal tabular-nums opacity-80">· {fmtTime(resume.pos)}</span>}
              </Link>
            )}
            {g.files.some((f) => f.episode != null) && <Link to={`/episodes/${g.kind}/${encodeURIComponent(g.name)}`} className="inline-flex items-center gap-2 rounded-lg border border-line px-3 py-1.5 text-sm hover:border-accent-500/60"><LayoutGrid size={14} />Ver episódios</Link>}
            {meta && <Link to={`/title/${meta.source}/${meta.type}/${meta.id}`} className="inline-flex items-center gap-2 rounded-lg border border-line px-3 py-1.5 text-sm hover:border-accent-500/60"><ExternalLink size={14} />Página do título</Link>}
            <button onClick={() => remove(g.files.map((f) => f.id), `todos os ${g.files.length} arquivo(s)`)} className="inline-flex items-center gap-2 rounded-lg border border-line px-3 py-1.5 text-sm text-zinc-400 hover:border-red-500/60 hover:text-red-400"><Trash2 size={14} />Apagar tudo</button>
            <span className="ml-auto self-center text-xs text-zinc-500">{[`${g.files.length} arquivo(s)`, fmtBytes(g.size), qualitiesOf(g.files).join(' / ')].filter(Boolean).join(' · ')}</span>
          </div>
          {counted.length > 1 && (
            <div className="mb-6">
              <div className="mb-1.5 flex items-baseline justify-between text-xs">
                <span className="font-semibold text-zinc-300">{watched} de {counted.length} episódios assistidos</span>
                <span className="tabular-nums text-zinc-500">{Math.round(overall * 100)}%</span>
              </div>
              <Bar percent={overall * 100} />
            </div>
          )}
          {seasons.map(([label, fs]) => (
            <div key={label} className="mb-6">
              <h3 className="mb-2 text-xs font-bold uppercase tracking-widest text-accent-400">{label}</h3>
              <ul className="space-y-1.5">
                {fs.map((f, n) => {
                  const p = progressOf(f.id)
                  const ep = guideOf(f)
                  return (
                    <motion.li key={f.id} initial={{ opacity: 0, x: 20 }} animate={{ opacity: 1, x: 0 }} transition={{ delay: Math.min(n, 12) * 0.03 }}
                      className="glass group flex gap-3 rounded-xl p-2.5">
                      <Link to={`/watch/${f.id}`} className="relative aspect-video w-28 shrink-0 self-start overflow-hidden rounded-lg bg-surface2 sm:w-48">
                        {ep?.stillUrl ? <img src={ep.stillUrl} alt="" loading="lazy" className="h-full w-full object-cover transition group-hover:scale-105" />
                          : <div className="h-full w-full bg-gradient-to-br from-surface2 to-surface" />}
                        <span className="absolute inset-0 grid place-items-center bg-black/25 transition group-hover:bg-black/45">
                          <span className="grid h-10 w-10 place-items-center rounded-full bg-accent-600/90 shadow-lg transition group-hover:scale-110"><Play size={18} fill="white" className="ml-0.5" /></span>
                        </span>
                        {(p.done || p.ratio > 0) && <div className="absolute inset-x-0 bottom-0"><Bar percent={p.done ? 100 : p.ratio * 100} /></div>}
                      </Link>
                      <div className="min-w-0 flex-1">
                        <div className="flex items-baseline gap-2">
                          {f.episode != null && <span className="shrink-0 text-sm font-semibold tabular-nums text-zinc-500">{f.episode}</span>}
                          <Link to={`/watch/${f.id}`} className="line-clamp-2 text-sm font-semibold leading-snug hover:text-accent-400 sm:truncate sm:text-base">{ep?.name ?? (f.episode != null ? `Episódio ${f.episode}` : f.name)}</Link>
                          {f.quality && <span title="Qualidade" className="shrink-0 self-center rounded border border-line px-1.5 py-px text-[10px] font-bold text-zinc-300">{f.quality}</span>}
                          {p.done && <CheckCircle2 size={14} className="shrink-0 self-center text-emerald-400" />}
                          {ep?.runtime ? <span className="ml-auto hidden shrink-0 text-xs text-zinc-500 sm:inline">{ep.runtime} min</span> : null}
                        </div>
                        {ep?.overview && <p className="mt-1 line-clamp-2 text-xs leading-relaxed text-zinc-400 sm:line-clamp-3 sm:text-sm">{ep.overview}</p>}
                        <div className="mt-1 truncate text-[11px] text-zinc-600">{ep?.runtime ? <span className="sm:hidden">{ep.runtime} min · </span> : null}{f.name} · {fmtBytes(f.sizeBytes)}</div>
                        {p.ratio > 0 && !p.done && <div className="mt-0.5 text-[11px] text-zinc-500">Parou em {Math.round(p.ratio * 100)}%</div>}
                      </div>
                      <button title="Apagar arquivo" onClick={() => remove([f.id], `"${f.name}"`)} className="self-start p-1.5 text-zinc-500 opacity-0 transition hover:text-red-400 focus:opacity-100 group-hover:opacity-100 max-md:opacity-100"><Trash2 size={16} /></button>
                    </motion.li>
                  )
                })}
              </ul>
            </div>
          ))}
        </div>
      </motion.aside>
    </motion.div>
  )
}

export default function Library() {
  useProgressSync()
  const [params, setParams] = useSearchParams()
  const raw = params.get('tab')
  const scope: Scope = raw === 'cinema' || raw === 'anime' ? raw : 'all'
  const { data, loading, reload } = useAsync(() => api<LibraryFile[]>('/library'), [])
  const toast = useToast()
  const [q, setQ] = useState('')
  const [sort, setSort] = useState('recent')
  const [openKey, setOpenKey] = useState<string | null>(null)

  const groups = useMemo<Group[]>(() => {
    const m = new Map<string, Group>()
    ;(data ?? []).forEach((f) => {
      const key = `${f.kind}|${f.group}`
      const g = m.get(key) ?? { key, name: f.group, kind: f.kind, files: [], size: 0, modified: 0 }
      g.files.push(f); g.size += f.sizeBytes; g.modified = Math.max(g.modified, Date.parse(f.modified) || 0)
      m.set(key, g)
    })
    return [...m.values()]
  }, [data])
  const metas = useMetas(groups)

  const visible = groups.filter((g) => {
    const meta = metas[g.key]
    const eff = g.kind === 'GENERAL' ? (meta?.kind ?? 'GENERAL') : g.kind
    const inScope = scope === 'all' || eff === 'GENERAL' || (scope === 'anime' ? eff === 'ANIME' : eff === 'MOVIE' || eff === 'SERIES')
    return inScope && (!q || (g.name + ' ' + (meta?.title ?? '')).toLowerCase().includes(q.toLowerCase()))
  }).sort((a, b) => sort === 'az' ? a.name.localeCompare(b.name) : sort === 'size' ? b.size - a.size
    : sort === 'score' ? (metas[b.key]?.rating ?? 0) - (metas[a.key]?.rating ?? 0) : b.modified - a.modified)

  const total = visible.reduce((s, g) => s + g.size, 0)
  const open = groups.find((g) => g.key === openKey)
  const scopeFiles = visible.flatMap((g) => g.files)
  const removeGroup = async (g: Group) => {
    const title = metas[g.key]?.title ?? g.name
    if (!confirm(`Apagar "${title}" (${g.files.length} arquivo(s), ${fmtBytes(g.size)}) do disco? Esta ação não pode ser desfeita.`)) return
    try { await api('/library/delete', { method: 'POST', json: { ids: g.files.map((f) => f.id) } }); toast('Arquivo(s) apagado(s)'); reload() }
    catch (e) { toast((e as Error).message, 'err') }
  }

  return (
    <div>
      <PageTitle sub={loading ? undefined : `${visible.length} título(s) · ${scopeFiles.length} arquivo(s) · ${fmtBytes(total)}`}>
        Minha biblioteca
      </PageTitle>
      <div className="mb-6 flex gap-6 border-b border-line/60">
        {SCOPES.map(([k, label]) => (
          <button key={k} onClick={() => setParams(k === 'all' ? {} : { tab: k }, { replace: true })}
            className={`relative pb-3 text-sm font-semibold transition ${scope === k ? 'text-white' : 'text-zinc-400 hover:text-zinc-200'}`}>
            {label}
            {scope === k && <motion.span layoutId="lib-tab" className="absolute inset-x-0 -bottom-px h-0.5 bg-accent-500" />}
          </button>
        ))}
      </div>
      <ContinueRow files={scopeFiles} />
      <div className="mb-6 flex flex-wrap items-center gap-3">
        <div className="relative min-w-[220px] flex-1 md:max-w-sm">
          <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-zinc-400" />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Filtrar por nome…"
            className="w-full rounded-full border border-line bg-surface/70 py-2 pl-9 pr-4 text-sm outline-none transition focus:border-accent-500 focus:ring-2 focus:ring-accent-500/20" />
        </div>
        <div className="flex rounded-full border border-line bg-surface/70 p-1">
          {SORTS.map(([k, label]) => (
            <button key={k} onClick={() => setSort(k)} className="relative rounded-full px-3.5 py-1.5 text-xs font-semibold">
              {sort === k && <motion.span layoutId="lib-sort" className="absolute inset-0 rounded-full bg-accent-600" transition={{ type: 'spring', damping: 26, stiffness: 320 }} />}
              <span className={`relative ${sort === k ? 'text-white' : 'text-zinc-400 hover:text-white'}`}>{label}</span>
            </button>
          ))}
        </div>
      </div>
      {loading ? <Spinner /> : visible.length === 0 ? (
        <motion.div initial={{ opacity: 0, scale: 0.95 }} animate={{ opacity: 1, scale: 1 }} className="glass mx-auto mt-10 max-w-md rounded-3xl p-10 text-center">
          <HardDrive size={44} className="mx-auto mb-4 text-accent-400" />
          <h3 className="font-display text-2xl font-semibold">Sua biblioteca está vazia</h3>
          <p className="mt-2 text-sm text-zinc-400">Baixe algo pelo catálogo e ele aparece aqui, com capa, nota e progresso de cada episódio.</p>
        </motion.div>
      ) : (
        <div className="grid grid-cols-2 gap-x-4 gap-y-8 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6">
          <AnimatePresence mode="popLayout">
            {visible.map((g, i) => <LibraryCard key={g.key} g={g} meta={metas[g.key]} index={i} onOpen={() => setOpenKey(g.key)} onDelete={() => removeGroup(g)} />)}
          </AnimatePresence>
          {groups.length > 0 && Object.keys(metas).length < groups.length && <PosterSkeleton fluid />}
        </div>
      )}
      <AnimatePresence>{open && <Detail key={open.key} g={open} meta={metas[open.key]} onClose={() => setOpenKey(null)} onChanged={reload} />}</AnimatePresence>
    </div>
  )
}
