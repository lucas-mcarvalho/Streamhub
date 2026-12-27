import { isAndroid } from '../lib/native'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { BookOpen, Pause, Play, Plus, Check, X } from 'lucide-react'
import { currentSeason, list, genrePt, GENRES, type Anime } from '../lib/anilist'
import { catalog, catalogs, type MetaPreview } from '../lib/addons'
import { HISTORY_KEY, LIST_KEY, removeProgress, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { animePoster, metaPoster, Row } from '../components/cards'
import { rows as recRows, type RecRow } from '../lib/recs'
import { btn, btnGhost, Chip, Img, Notice } from '../components/ui'
import { UpdateBanner } from '../components/Update'

function useList(key: string, load: () => Promise<Anime[]>) {
  const [items, setItems] = useState<Anime[]>()
  const [error, setError] = useState<string>()
  useEffect(() => { load().then(setItems).catch((e) => setError((e as Error).message)) }, [key]) // eslint-disable-line react-hooks/exhaustive-deps
  return { items, error }
}

/** Destaque do topo: os animes em alta, trocando sozinho a cada 7 segundos. */
function Hero({ items }: { items: Anime[] }) {
  const [i, setI] = useState(0)
  const [paused, setPaused] = useState(() => isAndroid && window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  const start = useRef<React.Touch | null>(null)
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const withArt = items.filter((a) => a.banner).slice(0, 6)
  useEffect(() => {
    if (withArt.length < 2 || paused) return
    const t = setInterval(() => setI((v) => (v + 1) % withArt.length), 7000)
    return () => clearInterval(t)
  }, [withArt.length, paused])
  const a = withArt[i % Math.max(1, withArt.length)]
  if (!a) return <div className="shimmer h-[56vh] max-h-[460px]" />
  const saved = mylist.some((x) => x.ref === 'anilist:' + a.id)
  return (
    <div className="cinema relative h-[56vh] max-h-[460px] overflow-hidden"
      onTouchStart={e => { if (isAndroid) start.current = e.touches.length === 1 ? e.touches[0] : null }}
      onTouchEnd={e => {
        if (!start.current || withArt.length < 2) return
        const dx = e.changedTouches[0].clientX - start.current.clientX
        const dy = e.changedTouches[0].clientY - start.current.clientY
        start.current = null
        if (Math.abs(dx) > Math.max(46, Math.abs(dy) * 1.5)) {
          setPaused(true)
          setI((i + withArt.length + (dx < 0 ? 1 : -1)) % withArt.length)
        }
      }}>
      <Img key={a.id} src={a.banner} className="absolute inset-0 h-full w-full scale-105" />
      <div className="fade-bottom absolute inset-0" />
      <div className="safe-top absolute inset-x-0 top-0 flex items-center justify-between px-4 pt-3">
        <span className="rounded-full bg-black/40 px-3 py-1 text-sm font-black tracking-tight text-white backdrop-blur">{isAndroid && <b className="hub-mark">StreamHub</b>}Animes</span>
        <Link to="/guia" className="press flex items-center gap-1 rounded-full bg-black/40 px-3 py-1.5 text-xs font-semibold text-white backdrop-blur">{isAndroid ? <span className="lume" aria-hidden="true" /> : <BookOpen size={14} />}Guia</Link>
      </div>
      <div className="absolute inset-x-0 bottom-0 animate-rise px-4 pb-4" key={'t' + a.id}>
        <p className="text-[11px] font-bold uppercase tracking-widest text-accent-400">Em alta</p>
        <h1 className="mt-1 line-clamp-2 text-3xl font-black leading-tight">{a.title}</h1>
        <p className="mt-1 text-xs text-muted">{[a.year, a.genres.slice(0, 3).map(genrePt).join(' · ')].filter(Boolean).join(' · ')}</p>
        <div className="mt-3 flex gap-2">
          <Link to={`/anime/${a.id}`} className={btn + ' flex-1'}><Play size={17} className="fill-current" />Assistir</Link>
          <button aria-pressed={saved} className={btnGhost} onClick={() => toggleList({ ref: 'anilist:' + a.id, title: a.title, cover: a.cover, banner: a.banner })}>
            {saved ? <Check size={17} /> : <Plus size={17} />}Minha lista
          </button>
        </div>
        <div className="reel-controls mt-3 flex justify-center gap-1.5">
          {withArt.map((x, j) => <button key={x.id} aria-label={x.title} onClick={() => { setI(j); if (isAndroid) setPaused(true) }} aria-current={j === i % withArt.length} className={`h-1.5 rounded-full transition-all ${j === i % withArt.length ? 'w-5 bg-accent-500' : 'w-1.5 bg-fg/30'}`} />)}
          {isAndroid && withArt.length > 1 && <button className="play-reel" onClick={() => setPaused(!paused)} aria-label={paused ? 'Reproduzir destaques' : 'Pausar destaques'}>
            {paused ? <Play size={15} /> : <Pause size={15} />}
          </button>}
        </div>
      </div>
    </div>
  )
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
          <div key={p.ref} className="relative w-[58vw] max-w-[260px] shrink-0">
            <Link to={to} className="press block">
              <div className="relative aspect-video overflow-hidden rounded-xl">
                <Img src={p.banner ?? p.cover} className="h-full w-full" />
                <div className="absolute inset-0 grid place-items-center bg-black/25"><span className="grid h-11 w-11 place-items-center rounded-full bg-black/50 text-white backdrop-blur"><Play size={20} className="ml-0.5 fill-current" /></span></div>
                <div className="absolute inset-x-0 bottom-0 h-1 bg-white/25"><div className="h-full bg-accent-500" style={{ width: `${p.finished ? 100 : pct}%` }} /></div>
              </div>
              <p className="mt-1.5 truncate text-xs font-semibold">{p.title}</p>
              <p className="truncate text-[11px] text-muted">{p.episode != null ? (p.finished ? `Próximo: episódio ${p.episode + 1}` : `Episódio ${p.episode}`) : 'Filme'}{p.episodeTitle && !p.finished ? ' · ' + p.episodeTitle : ''}</p>
            </Link>
            <button aria-label="Tirar de Continuar assistindo" onClick={() => removeProgress(p.ref)} className="absolute right-1.5 top-1.5 rounded-full bg-black/55 p-1 text-white"><X size={13} /></button>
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
    <div className="animate-fade">
      {trending.error ? <div className="safe-top p-4 pt-10"><Notice text={`Não deu para carregar o catálogo: ${trending.error}. Confira a internet.`} /></div> : <Hero items={trending.items ?? []} />}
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
