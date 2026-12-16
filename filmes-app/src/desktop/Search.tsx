import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { catalog, searchCatalogs, type MetaPreview } from '../lib/addons'
import { rowPage } from '../lib/catalog'
import { Spinner } from '../components/ui'
import { Card } from './parts'
import { Page } from './Lists'

export default function Search() {
  const [params] = useSearchParams()
  const q = params.get('q') ?? ''
  const [found, setFound] = useState<MetaPreview[]>()

  useEffect(() => {
    let alive = true
    setFound(undefined)
    const jobs = q
      ? searchCatalogs().filter((c) => c.catalog.type === 'movie' || c.catalog.type === 'series').map((c) => catalog(c.addon, c.catalog, q))
      : [rowPage({ type: 'movie', catalog: 'tmdb.trending' }), rowPage({ type: 'series', catalog: 'tmdb.trending' })]
    Promise.all(jobs.map((j) => j.catch(() => [] as MetaPreview[]))).then((lists) => {
      const seen = new Set<string>()
      if (alive) setFound(lists.flat().filter((x) => !seen.has(x.type + x.id) && !!seen.add(x.type + x.id)))
    })
    return () => { alive = false }
  }, [q])

  return (
    <Page title={q ? `Resultados para “${q}”` : 'Em alta'}>
      {!found ? <Spinner className="w-full" /> : found.length ? found.map((m) => <Card key={m.type + m.id} m={m} />)
        : <p className="w-full pt-16 text-center text-muted">Nada com esse nome. Tente o nome original ou só uma parte dele.</p>}
    </Page>
  )
}
