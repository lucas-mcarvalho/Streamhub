import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { currentSeason, genrePt, GENRES, list, type Anime } from '../lib/anilist'
import { HISTORY_KEY, LIST_KEY, removeProgress, useStored, type Progress, type Saved } from '../lib/store'
import { rows as recRows, type RecRow } from '../lib/recs'
import { Chip, Notice } from '../components/ui'
import Hero, { useRowsReturn } from './Hero'
import { animeCard, Card, linkOf, Strip, WideCard } from './parts'

function useList(load: () => Promise<Anime[]>) {
  const [items, setItems] = useState<Anime[]>()
  const [error, setError] = useState<string>()
  useEffect(() => { load().then(setItems).catch((e) => setError((e as Error).message)) }, []) // eslint-disable-line react-hooks/exhaustive-deps
  return { items, error }
}

const Row = ({ title, items }: { title: string; items?: ReactNode[] }) => (
  <Strip title={title}>{items ?? Array.from({ length: 6 }, (_, i) => <div key={i} className="shimmer aspect-[2/3] w-[150px] shrink-0 rounded-xl" />)}</Strip>
)

export default function Home() {
  const { season, year } = currentSeason()
  const trending = useList(() => list({ sort: 'TRENDING_DESC', perPage: 24 }))
  const seasonal = useList(() => list({ sort: 'POPULARITY_DESC', season, year, perPage: 24 }))
  const popular = useList(() => list({ sort: 'POPULARITY_DESC', perPage: 24 }))
  const top = useList(() => list({ sort: 'SCORE_DESC', perPage: 24 }))
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [recs, setRecs] = useState<RecRow[]>([])
  useEffect(() => { recRows().then(setRecs).catch(() => undefined) }, [])
  const rows = useRef<HTMLDivElement>(null)
  useRowsReturn(rows)
  const cont = Object.values(history).sort((a, b) => b.updated - a.updated).slice(0, 15)
  const seasonName = { WINTER: 'Inverno', SPRING: 'Primavera', SUMMER: 'Verão', FALL: 'Outono' }[season]
  return (
    <div data-home className="pb-16">
      {trending.error ? <div className="p-8"><Notice text={`Não deu para carregar o catálogo: ${trending.error}. Confira a internet.`} /></div> : <Hero items={trending.items ?? []} rows={rows} />}
      <div data-group ref={rows}>
      {!!cont.length && <Strip title="Continuar assistindo">{cont.map((p) => <WideCard key={p.ref} p={p} onRemove={() => removeProgress(p.ref)} />)}</Strip>}
      {!!mylist.length && <Strip title="Minha lista">{mylist.map((s) => <Card key={s.ref} to={linkOf(s.ref)} title={s.title} cover={s.cover} />)}</Strip>}
      <Row title="Em alta agora" items={trending.items?.map(animeCard)} />
      {recs.map((r) => <Strip key={r.key} title={r.title} sub={r.subtitle}>{r.items.map(animeCard)}</Strip>)}
      <div className="no-scrollbar mb-3 flex gap-2 overflow-x-auto px-8 py-1">
        {GENRES.map((g) => <Link key={g} to={`/buscar?g=${encodeURIComponent(g)}`}><Chip>{genrePt(g)}</Chip></Link>)}
      </div>
      <Row title={`Temporada de ${seasonName} ${year}`} items={seasonal.items?.map(animeCard)} />
      <Row title="Mais populares" items={popular.items?.map(animeCard)} />
      <Row title="Mais bem avaliados" items={top.items?.map(animeCard)} />
      <p className="px-8 pt-6 text-center text-[11px] text-muted">Catálogo: AniList · Episódios: seus addons</p>
      </div>
    </div>
  )
}
