import { useEffect, useRef, useState } from 'react'
import { useParams } from 'react-router-dom'
import { currentSeason, list, type Anime } from '../lib/anilist'
import { catalog, catalogs, type MetaPreview } from '../lib/addons'
import { animePoster, Grid, metaPoster, PageHeader } from '../components/cards'
import { Notice, Spinner } from '../components/ui'

const LISTS: Record<string, { title: string; sort: 'TRENDING_DESC' | 'POPULARITY_DESC' | 'SCORE_DESC'; season?: boolean }> = {
  trending: { title: 'Em alta agora', sort: 'TRENDING_DESC' },
  season: { title: 'Desta temporada', sort: 'POPULARITY_DESC', season: true },
  popular: { title: 'Mais populares', sort: 'POPULARITY_DESC' },
  top: { title: 'Mais bem avaliados', sort: 'SCORE_DESC' },
}

/** "Ver tudo" de uma fileira: lista que carrega mais ao chegar no fim. */
export default function Browse() {
  const { kind = 'trending' } = useParams()
  const addonIdx = kind.startsWith('addon-') ? Number(kind.slice(6)) : -1
  const c = addonIdx >= 0 ? catalogs()[addonIdx] : undefined
  const def = LISTS[kind]
  const [items, setItems] = useState<Anime[]>([])
  const [metas, setMetas] = useState<MetaPreview[]>()
  const [page, setPage] = useState(1)
  const [done, setDone] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string>()
  const end = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (c) { catalog(c.addon, c.catalog).then(setMetas).catch((e) => setError((e as Error).message)); return }
    if (!def || done) return
    setLoading(true)
    const { season, year } = currentSeason()
    list({ sort: def.sort, page, perPage: 30, ...(def.season ? { season, year } : {}) })
      .then((r) => { setItems((prev) => [...prev, ...r.filter((a) => !prev.some((p) => p.id === a.id))]); if (r.length < 30) setDone(true) })
      .catch((e) => setError((e as Error).message)).finally(() => setLoading(false))
  }, [page]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    const el = end.current
    if (!el || c) return
    const io = new IntersectionObserver((e) => { if (e[0].isIntersecting && !loading && !done) setPage((p) => p + 1) }, { rootMargin: '600px' })
    io.observe(el)
    return () => io.disconnect()
  }, [loading, done]) // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="animate-fade">
      <PageHeader title={c ? c.catalog.name ?? c.catalog.id : def?.title ?? 'Explorar'} sub={c?.addon.manifest.name} />
      <div className="pt-4">
        {error && <div className="mb-4 px-4"><Notice text={error} /></div>}
        {c ? (metas ? <Grid>{metas.map((m) => metaPoster(m, true))}</Grid> : !error && <Spinner />) : <Grid>{items.map((a) => animePoster(a, true))}</Grid>}
        {loading && <Spinner />}
        <div ref={end} className="h-4" />
      </div>
    </div>
  )
}
