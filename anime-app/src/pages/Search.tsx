import { useEffect, useState } from 'react'
import { Nori } from '../components/Nori'
import { useSearchParams } from 'react-router-dom'
import { Search as SearchIcon, X } from 'lucide-react'
import { GENRES, genrePt, list, type Anime } from '../lib/anilist'
import { catalog, searchCatalogs, type MetaPreview } from '../lib/addons'
import { animePoster, Grid, metaPoster, PageHeader } from '../components/cards'
import { Chip, input, Notice, Spinner } from '../components/ui'

/** Busca no AniList (por nome em qualquer idioma) e nos catálogos dos addons que aceitam busca. */
export default function Search() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const genre = params.get('g') ?? ''
  const sort = (['POPULARITY_DESC', 'SCORE_DESC', 'TRENDING_DESC'].includes(params.get('s') ?? '') ? params.get('s') : 'POPULARITY_DESC') as 'POPULARITY_DESC' | 'SCORE_DESC' | 'TRENDING_DESC'
  const [text, setText] = useState(q)
  const [anime, setAnime] = useState<Anime[]>()
  const [fromAddons, setFromAddons] = useState<MetaPreview[]>([])
  const [error, setError] = useState<string>()

  // espera a pessoa parar de digitar
  useEffect(() => {
    const t = setTimeout(() => { if (text.trim() !== q) setParams(text.trim() ? { q: text.trim() } : genre ? { g: genre } : {}, { replace: true }) }, 450)
    return () => clearTimeout(t)
  }, [text]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    setError(undefined); setAnime(undefined); setFromAddons([])
    if (!q && !genre) { list({ sort: 'TRENDING_DESC', perPage: 30, page: 2 }).then(setAnime).catch((e) => setError((e as Error).message)); return }
    let alive = true
    list({ sort: q ? 'SEARCH_MATCH' : sort, search: q || undefined, genre: genre || undefined, perPage: 30 })
      .then((r) => alive && setAnime(r)).catch((e) => alive && setError((e as Error).message))
    if (q) {
      for (const c of searchCatalogs()) {
        catalog(c.addon, c.catalog, q).then((m) => alive && setFromAddons((prev) => {
          const seen = new Set(prev.map((x) => x.type + x.id))
          return [...prev, ...m.filter((x) => !seen.has(x.type + x.id)).slice(0, 18)]
        })).catch(() => {})
      }
    }
    return () => { alive = false }
  }, [q, genre, sort])

  return (
    <div className="animate-fade">
      <PageHeader title="Buscar" />
      <div className="px-4 pt-3">
        <div className="relative">
          <SearchIcon size={18} className="pointer-events-none absolute left-3.5 top-1/2 -translate-y-1/2 text-muted" />
          <input value={text} onChange={(e) => setText(e.target.value)} placeholder="Nome do anime" className={input + ' pl-10 pr-10'} enterKeyHint="search"
            onKeyDown={(e) => { if (e.key === 'Enter') { (e.target as HTMLInputElement).blur(); setParams(text.trim() ? { q: text.trim() } : {}) } }} />
          {text && <button aria-label="Limpar" onClick={() => { setText(''); setParams({}) }} className="absolute right-3 top-1/2 -translate-y-1/2 text-muted"><X size={18} /></button>}
        </div>
      </div>
      {!q && (
        <div className="no-scrollbar mt-3 flex gap-1.5 overflow-x-auto px-4">
          <Chip on={!genre} onClick={() => setParams({})}>Em alta</Chip>
          {GENRES.map((g) => <Chip key={g} on={genre === g} onClick={() => setParams({ g })}>{genrePt(g)}</Chip>)}
        </div>
      )}
      {!q && genre && (
        <div className="no-scrollbar mt-2 flex gap-1.5 overflow-x-auto px-4">
          {([['POPULARITY_DESC', 'Populares'], ['SCORE_DESC', 'Mais bem avaliados'], ['TRENDING_DESC', 'Em alta']] as const).map(([v, label]) => <Chip key={v} on={sort === v} onClick={() => setParams({ g: genre, s: v })}>{label}</Chip>)}
        </div>
      )}
      <h2 className="px-4 pb-2 pt-5 text-sm font-bold text-muted">{q ? `Resultados para “${q}”` : genre ? `${{ POPULARITY_DESC: 'Populares', SCORE_DESC: 'Mais bem avaliados', TRENDING_DESC: 'Em alta' }[sort]} em ${genrePt(genre)}` : 'Descubra'}</h2>
      {error ? <div className="px-4"><Notice text={error} /></div>
        : !anime ? <Spinner />
        : anime.length ? <Grid>{anime.map((a) => animePoster(a, true))}</Grid>
        : <div className="grid justify-items-center px-4 pt-4 text-center text-sm text-muted"><Nori pose="procura" className="mb-3 w-28" />Nada no catálogo com esse nome. Tente o nome em inglês ou japonês (romaji).</div>}
      {fromAddons.length > 0 && (
        <>
          <h2 className="px-4 pb-2 pt-6 text-sm font-bold text-muted">Nos catálogos dos addons</h2>
          <Grid>{fromAddons.map((m) => metaPoster(m, true))}</Grid>
        </>
      )}
    </div>
  )
}
