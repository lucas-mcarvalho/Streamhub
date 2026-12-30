import { useEffect, useState } from 'react'
import { Nori } from '../components/Nori'
import { useSearchParams } from 'react-router-dom'
import { GENRES, genrePt, list, type Anime } from '../lib/anilist'
import { catalog, searchCatalogs, type MetaPreview } from '../lib/addons'
import { Chip, Notice, Spinner } from '../components/ui'
import { animeCard, Card, linkOf } from './parts'
import { Page } from './Lists'

export default function Search() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const genre = params.get('g') ?? ''
  const [anime, setAnime] = useState<Anime[]>()
  const [fromAddons, setFromAddons] = useState<MetaPreview[]>([])
  const [error, setError] = useState<string>()

  useEffect(() => {
    let alive = true
    setError(undefined); setAnime(undefined); setFromAddons([])
    list({ sort: q ? 'SEARCH_MATCH' : genre ? 'POPULARITY_DESC' : 'TRENDING_DESC', search: q || undefined, genre: genre || undefined, perPage: 40 })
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
  }, [q, genre])

  return (
    <Page title={q ? `Resultados para “${q}”` : genre ? genrePt(genre) : 'Em alta'} head={!q && (
      <div className="flex w-full flex-wrap gap-2">
        <Chip on={!genre} onClick={() => setParams({}, { replace: true })}>Em alta</Chip>
        {GENRES.map((g) => <Chip key={g} on={genre === g} onClick={() => setParams({ g }, { replace: true })}>{genrePt(g)}</Chip>)}
      </div>
    )}>
      {error ? <Notice text={error} /> : !anime ? <Spinner className="w-full" /> : anime.length ? anime.map(animeCard)
        : <div className="grid w-full justify-items-center pt-10 text-center text-muted"><Nori pose="procura" className="mb-3 w-32" />Nada no catálogo com esse nome. Tente o nome em inglês ou japonês (romaji).</div>}
      {fromAddons.length > 0 && <>
        <h2 className="display w-full pt-4 text-2xl">Nos catálogos dos addons</h2>
        {fromAddons.map((m) => <Card key={m.type + m.id} to={linkOf(`${m.type}|${m.id}`)} title={m.name} cover={m.poster} sub={m.releaseInfo} />)}
      </>}
    </Page>
  )
}
