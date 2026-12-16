import { useEffect, useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { Check, Info, Play, Plus } from 'lucide-react'
import { currentSeason, genrePt, GENRES, list, type Anime } from '../lib/anilist'
import { HISTORY_KEY, LIST_KEY, removeProgress, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { rows as recRows, type RecRow } from '../lib/recs'
import { Chip, Img, Notice } from '../components/ui'
import { animeCard, Card, linkOf, primary, secondary, Strip, WideCard } from './parts'

function useList(load: () => Promise<Anime[]>) {
  const [items, setItems] = useState<Anime[]>()
  const [error, setError] = useState<string>()
  useEffect(() => { load().then(setItems).catch((e) => setError((e as Error).message)) }, []) // eslint-disable-line react-hooks/exhaustive-deps
  return { items, error }
}

/** Destaque: os animes em alta, trocando a cada 8 segundos. */
function Hero({ items }: { items: Anime[] }) {
  const [i, setI] = useState(0)
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const withArt = items.filter((a) => a.banner).slice(0, 6)
  useEffect(() => {
    if (withArt.length < 2) return
    const t = setInterval(() => setI((v) => (v + 1) % withArt.length), 8000)
    return () => clearInterval(t)
  }, [withArt.length])
  const a = withArt[i % Math.max(1, withArt.length)]
  if (!a) return <div className="hero shimmer" />
  const ref = 'anilist:' + a.id
  const saved = mylist.some((x) => x.ref === ref)
  return (
    <div className="hero">
      <Img key={a.id} src={a.banner!} className="absolute inset-0 -z-20 h-full w-full" />
      <div className="hero-shade absolute inset-0 -z-10" />
      <h1 className="display line-clamp-2 text-5xl">{a.title}</h1>
      <p className="mt-2 text-sm text-muted">{[a.score ? `★ ${a.score.toFixed(1).replace('.', ',')}` : '', a.year, a.genres.slice(0, 3).map(genrePt).join(' · ')].filter(Boolean).join('  ·  ')}</p>
      <div className="mt-4 flex gap-3">
        <Link to={`/anime/${a.id}?ep=1`} className={primary}><Play size={17} className="fill-current" />Assistir</Link>
        <Link to={`/anime/${a.id}`} className={secondary}><Info size={17} />Detalhes</Link>
        <button className={secondary + ' px-3'} title={saved ? 'Tirar da minha lista' : 'Pôr na minha lista'} onClick={() => toggleList({ ref, title: a.title, cover: a.cover, banner: a.banner })}>
          {saved ? <Check size={17} /> : <Plus size={17} />}
        </button>
      </div>
    </div>
  )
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
  const cont = Object.values(history).sort((a, b) => b.updated - a.updated).slice(0, 15)
  const seasonName = { WINTER: 'Inverno', SPRING: 'Primavera', SUMMER: 'Verão', FALL: 'Outono' }[season]
  return (
    <div className="pb-16">
      {trending.error ? <div className="p-8"><Notice text={`Não deu para carregar o catálogo: ${trending.error}. Confira a internet.`} /></div> : <Hero items={trending.items ?? []} />}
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
  )
}
