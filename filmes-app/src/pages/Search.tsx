import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Search as SearchIcon, X } from 'lucide-react'
import { catalog, catalogs, searchable, type MetaPreview } from '../lib/addons'
import { browseLink, genres, rowPage, type Kind } from '../lib/catalog'
import { Grid, metaPoster, PageHeader } from '../components/cards'
import { Chip, input, Notice, Spinner } from '../components/ui'

/** Busca nos catálogos dos addons que aceitam busca (o TMDB acha pelo nome em português ou no original). */
export default function Search() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const [kind, setKind] = useState<Kind>('movie')
  const [text, setText] = useState(q)
  const [found, setFound] = useState<MetaPreview[]>()
  const [discover, setDiscover] = useState<MetaPreview[]>()
  const [error, setError] = useState<string>()

  // espera a pessoa parar de digitar
  useEffect(() => {
    const t = setTimeout(() => { if (text.trim() !== q) setParams(text.trim() ? { q: text.trim() } : {}, { replace: true }) }, 450)
    return () => clearTimeout(t)
  }, [text]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    setError(undefined); setFound(undefined)
    if (!q) return
    let alive = true
    const cats = catalogs().filter((c) => searchable(c.catalog) && (c.catalog.type === 'movie' || c.catalog.type === 'series'))
    if (!cats.length) { setError('Nenhum addon instalado faz busca: reinstale o The Movie Database na aba Addons'); return }
    let left = cats.length
    for (const c of cats) {
      catalog(c.addon, c.catalog, q)
        .then((m) => alive && setFound((prev) => {
          const seen = new Set((prev ?? []).map((x) => x.type + x.id))
          return [...(prev ?? []), ...m.filter((x) => !seen.has(x.type + x.id))]
        }))
        .catch(() => undefined)
        .finally(() => { if (alive && --left === 0) setFound((prev) => prev ?? []) })
    }
    return () => { alive = false }
  }, [q])

  useEffect(() => {
    if (q) return
    setDiscover(undefined)
    rowPage({ type: kind, catalog: 'tmdb.trending' }).then(setDiscover).catch((e) => setError((e as Error).message))
  }, [q, kind])

  // os mais conhecidos primeiro: com nota e pôster
  const sorted = (found ?? []).slice().sort((a, b) => Number(!!b.poster) - Number(!!a.poster))
  return (
    <div className="animate-fade">
      <PageHeader title="Buscar" />
      <div className="px-4 pt-3">
        <div className="relative">
          <SearchIcon size={18} className="pointer-events-none absolute left-3.5 top-1/2 -translate-y-1/2 text-muted" />
          <input value={text} onChange={(e) => setText(e.target.value)} placeholder="Nome do filme ou da série" className={input + ' pl-10 pr-10'} enterKeyHint="search"
            onKeyDown={(e) => { if (e.key === 'Enter') { (e.target as HTMLInputElement).blur(); setParams(text.trim() ? { q: text.trim() } : {}) } }} />
          {text && <button aria-label="Limpar" onClick={() => { setText(''); setParams({}) }} className="absolute right-3 top-1/2 -translate-y-1/2 text-muted"><X size={18} /></button>}
        </div>
      </div>
      {q ? (
        <>
          <h2 className="px-4 pb-2 pt-5 text-sm font-bold text-muted">Resultados para “{q}”</h2>
          {error ? <div className="px-4"><Notice text={error} /></div>
            : !found ? <Spinner />
            : sorted.length ? <Grid>{sorted.map((m) => metaPoster(m, true, true))}</Grid>
            : <p className="px-4 text-sm text-muted">Nada com esse nome. Tente o nome original (em inglês) ou só uma parte dele.</p>}
        </>
      ) : (
        <>
          <div className="mt-3 flex gap-1.5 px-4">
            <Chip on={kind === 'movie'} onClick={() => setKind('movie')}>Filmes</Chip>
            <Chip on={kind === 'series'} onClick={() => setKind('series')}>Séries</Chip>
          </div>
          <h2 className="px-4 pb-2 pt-4 text-sm font-bold text-muted">Gêneros</h2>
          <div className="flex flex-wrap gap-1.5 px-4">
            {genres(kind).map((g) => (
              <Link key={g} to={browseLink({ type: kind, catalog: 'tmdb.top', genre: g, title: g })}
                className="press rounded-full bg-surface px-3 py-1.5 text-xs font-semibold ring-1 ring-line/60">{g}</Link>
            ))}
          </div>
          <h2 className="px-4 pb-2 pt-5 text-sm font-bold text-muted">{kind === 'movie' ? 'Filmes em alta' : 'Séries em alta'}</h2>
          {error ? <div className="px-4"><Notice text={error} /></div> : !discover ? <Spinner /> : <Grid>{discover.map((m) => metaPoster(m, true))}</Grid>}
        </>
      )}
    </div>
  )
}
