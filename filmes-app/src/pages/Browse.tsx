import { useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import type { MetaPreview } from '../lib/addons'
import { browseLink, genres, rowPage, type Kind } from '../lib/catalog'
import { Grid, metaPoster, PageHeader } from '../components/cards'
import { Chip, Notice, Spinner } from '../components/ui'

/** "Ver tudo" de uma fileira (ou um gênero da busca): lista que carrega mais ao chegar no fim. */
export default function Browse() {
  const [params] = useSearchParams()
  const nav = useNavigate()
  const type = (params.get('type') ?? 'movie') as Kind
  const id = params.get('c') ?? 'tmdb.top'
  const genre = params.get('g') ?? undefined
  const title = params.get('t') ?? genre ?? 'Explorar'
  const [items, setItems] = useState<MetaPreview[]>([])
  const [page, setPage] = useState(0)
  const [done, setDone] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string>()
  const end = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (done) return
    setLoading(true)
    rowPage({ type, catalog: id, genre }, items.length)
      .then((r) => {
        const fresh = r.filter((a) => !items.some((p) => p.id === a.id))
        setItems((prev) => [...prev, ...fresh])
        if (!fresh.length || r.length < 20) setDone(true)
      })
      .catch((e) => setError((e as Error).message)).finally(() => setLoading(false))
  }, [page]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    const el = end.current
    if (!el) return
    const io = new IntersectionObserver((e) => { if (e[0].isIntersecting && !loading && !done && items.length) setPage((p) => p + 1) }, { rootMargin: '600px' })
    io.observe(el)
    return () => io.disconnect()
  }, [loading, done, items.length])

  return (
    <div className="animate-fade">
      <PageHeader title={title} sub={type === 'movie' ? 'Filmes' : 'Séries'} />
      {genre && (id === 'tmdb.top' || id === 'tmdb.latest') && (
        <div className="pt-3">
          <div className="no-scrollbar flex gap-1.5 overflow-x-auto px-4">
            {([['tmdb.top', 'Populares'], ['tmdb.latest', 'Lançamentos']] as const).map(([c, label]) =>
              <Chip key={c} on={id === c} onClick={() => nav(browseLink({ type, catalog: c, genre, title }), { replace: true })}>{label}</Chip>)}
          </div>
          <div className="no-scrollbar mt-2 flex gap-1.5 overflow-x-auto px-4">
            {genres(type).map((g) => <Chip key={g} on={g === genre} onClick={() => nav(browseLink({ type, catalog: id, genre: g, title: g }), { replace: true })}>{g}</Chip>)}
          </div>
        </div>
      )}
      <div className="pt-4">
        {error && <div className="mb-4 px-4"><Notice text={error} /></div>}
        <Grid>{items.map((m) => metaPoster(m, true))}</Grid>
        {loading && <Spinner />}
        <div ref={end} className="h-4" />
      </div>
    </div>
  )
}
