import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Play, X } from 'lucide-react'
import { currentSeason, list, genrePt, GENRES, type Anime } from '../lib/anilist'
import { catalog, catalogs, type MetaPreview } from '../lib/addons'
import { HISTORY_KEY, removeProgress, useStored, type Progress } from '../lib/store'
import { animePoster, metaPoster, Row } from '../components/cards'
import { rows as recRows, type RecRow } from '../lib/recs'
import { card, Chip, Img, Notice } from '../components/ui'
import Carousel from '../components/Carousel'
import { UpdateBanner } from '../components/Update'

function useList(key: string, load: () => Promise<Anime[]>) {
  const [items, setItems] = useState<Anime[]>()
  const [error, setError] = useState<string>()
  useEffect(() => { load().then(setItems).catch((e) => setError((e as Error).message)) }, [key]) // eslint-disable-line react-hooks/exhaustive-deps
  return { items, error }
}

/** Continuar assistindo: de onde parou em cada anime. */
function ContinueRow() {
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const items = Object.values(history).sort((a, b) => b.updated - a.updated).slice(0, 15)
  if (!items.length) return null
  return (
    <Row title="Continuar assistindo">
      {items.map((p) => {
        const to = p.ref.startsWith('anilist:') ? `/anime/${p.ref.slice(8)}?ep=${p.finished ? (p.episode ?? 0) + 1 : p.episode ?? ''}` : `/titulo/${p.ref.split('|').map(encodeURIComponent).join('/')}`
        const pct = p.duration ? Math.min(100, (p.position / p.duration) * 100) : 0
        return (
          <div key={p.ref} className={`${card} relative w-[80vw] max-w-[320px] shrink-0 overflow-hidden`}>
            <Link to={to} className="press flex items-stretch">
              <Img src={p.cover ?? p.banner} className="aspect-[2/3] w-[5.25rem] shrink-0" />
              <div className="flex min-w-0 flex-1 flex-col justify-center gap-1 py-2 pl-3 pr-9">
                <p className="line-clamp-2 text-[13px] font-bold leading-snug">{p.title}</p>
                <p className="truncate text-[11px] text-muted">{p.episode != null ? (p.finished ? `Próximo: episódio ${p.episode + 1}` : `Episódio ${p.episode}`) : 'Filme'}{p.episodeTitle && !p.finished ? ' · ' + p.episodeTitle : ''}</p>
                <div className="mt-1.5 flex items-center gap-2">
                  <span className="grid h-7 w-7 shrink-0 place-items-center rounded-full bg-accent-500 text-onaccent"><Play size={13} className="ml-0.5 fill-current" /></span>
                  <div className="h-1 flex-1 overflow-hidden rounded-full bg-fg/15"><div className="h-full bg-accent-500" style={{ width: `${p.finished ? 100 : pct}%` }} /></div>
                </div>
              </div>
            </Link>
            <button aria-label="Tirar de Continuar assistindo" onClick={() => removeProgress(p.ref)} className="absolute right-1 top-1 p-2 text-muted"><X size={15} /></button>
          </div>
        )
      })}
    </Row>
  )
}

/** Recomendações pelo que foi assistido (AniList): a mistura e uma fileira para cada título recente. */
function RecsRows() {
  const [rows, setRows] = useState<RecRow[]>([])
  useEffect(() => { recRows().then(setRows).catch(() => setRows([])) }, [])
  return <>{rows.map((r) => (
    <Row key={r.key} title={<>{r.title}{r.subtitle && <span className="mt-0.5 block text-xs font-medium text-muted">{r.subtitle}</span>}</>}>
      {r.items.map((a) => animePoster(a))}
    </Row>
  ))}</>
}

/** Categorias para escolher o que assistir: abre os animes do gênero (na Busca, com a ordem). */
function CategoryRow() {
  const nav = useNavigate()
  return (
    <Row title={<>Explorar por categoria<span className="mt-0.5 block text-xs font-medium text-muted">para escolher o que assistir</span></>}>
      {GENRES.map((g) => <Chip key={g} onClick={() => nav(`/buscar?g=${encodeURIComponent(g)}`)}>{genrePt(g)}</Chip>)}
    </Row>
  )
}

/** Uma fileira de um catálogo de addon (ex.: lançamentos do AnimesFHD). */
function AddonRow({ i }: { i: number }) {
  const c = catalogs()[i]
  const [items, setItems] = useState<MetaPreview[]>()
  const [failed, setFailed] = useState(false)
  useEffect(() => { catalog(c.addon, c.catalog).then((m) => setItems(m.slice(0, 20))).catch(() => setFailed(true)) }, [c.addon.url, c.catalog.id]) // eslint-disable-line react-hooks/exhaustive-deps
  if (failed || (items && !items.length)) return null
  return (
    <Row title={<>{c.catalog.name ?? c.catalog.id}<span className="ml-2 text-xs font-medium text-muted">{c.addon.manifest.name}</span></>} loading={!items}
      more={`/explorar/addon-${i}`}>
      {items?.map((m) => metaPoster(m))}
    </Row>
  )
}

export default function Home() {
  const { season, year } = currentSeason()
  const trending = useList('trending', () => list({ sort: 'TRENDING_DESC', perPage: 20 }))
  const seasonal = useList('season', () => list({ sort: 'POPULARITY_DESC', season, year, perPage: 20 }))
  const popular = useList('popular', () => list({ sort: 'POPULARITY_DESC', perPage: 20 }))
  const top = useList('top', () => list({ sort: 'SCORE_DESC', perPage: 20 }))
  const addonRows = catalogs().filter((c) => c.catalog.type === 'anime' || c.catalog.type === 'series' || /anime/i.test(c.addon.manifest.name)).length
  const seasonName = { WINTER: 'Inverno', SPRING: 'Primavera', SUMMER: 'Verão', FALL: 'Outono' }[season]
  return (
    <div data-home className="animate-fade">
      {trending.error ? <div className="safe-top p-4 pt-10"><Notice text={`Não deu para carregar o catálogo: ${trending.error}. Confira a internet.`} /></div> : <Carousel items={trending.items ?? []} />}
      <UpdateBanner />
      <ContinueRow />
      <RecsRows />
      <CategoryRow />
      <Row title="Em alta agora" loading={!trending.items} more="/explorar/trending">{trending.items?.map((a) => animePoster(a))}</Row>
      <Row title={`Temporada de ${seasonName} ${year}`} loading={!seasonal.items} more="/explorar/season">{seasonal.items?.map((a) => animePoster(a))}</Row>
      <Row title="Mais populares" loading={!popular.items} more="/explorar/popular">{popular.items?.map((a) => animePoster(a))}</Row>
      <Row title="Mais bem avaliados" loading={!top.items} more="/explorar/top">{top.items?.map((a) => animePoster(a))}</Row>
      {catalogs().slice(0, Math.min(8, Math.max(addonRows, 4))).map((_, i) => <AddonRow key={i} i={i} />)}
      <p className="px-4 pb-4 pt-8 text-center text-[11px] text-muted">Catálogo: AniList · Episódios: seus addons</p>
    </div>
  )
}
