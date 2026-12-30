import { isAndroid } from '../lib/native'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { BookOpen, Pause, Play, Plus, Check, X } from 'lucide-react'
import { catalog, catalogs, type MetaPreview } from '../lib/addons'
import { browseLink, findCatalog, genres, ROWS, rowPage, type Kind, type RowDef } from '../lib/catalog'
import { HISTORY_KEY, LIST_KEY, removeProgress, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { metaPoster, Row, titleLink } from '../components/cards'
import { btn, btnGhost, Chip, Img, Notice } from '../components/ui'
import { UpdateBanner } from '../components/Update'
import { Breu } from '../components/Breu'
import { rows as recRows, type RecRow } from '../lib/recs'

const refOf = (m: Pick<MetaPreview, 'type' | 'id'>) => `${m.type}|${m.id}`

/** Destaque do topo: filmes e séries em alta, trocando sozinho a cada 7 segundos. */
function Hero({ items }: { items: MetaPreview[] }) {
  const [i, setI] = useState(0)
  const [paused, setPaused] = useState(() => isAndroid && window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  const start = useRef<React.Touch | null>(null)
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const withArt = items.filter((a) => a.background).slice(0, 7)
  useEffect(() => {
    if (withArt.length < 2 || paused) return
    const t = setInterval(() => setI((v) => (v + 1) % withArt.length), 7000)
    return () => clearInterval(t)
  }, [withArt.length, paused])
  const a = withArt[i % Math.max(1, withArt.length)]
  if (!a) return <div className="shimmer h-[56vh] max-h-[460px]" />
  const saved = mylist.some((x) => x.ref === refOf(a))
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
      <Img key={a.id} src={a.background} className="absolute inset-0 h-full w-full scale-105" />
      <div className="fade-bottom absolute inset-0" />
      <div className="safe-top absolute inset-x-0 top-0 flex items-center justify-between px-4 pt-3">
        <span className="rounded-full bg-black/40 px-3 py-1 text-sm font-black tracking-tight text-white backdrop-blur">{isAndroid && <b className="hub-mark">StreamHub</b>}Filmes e Séries</span>
        <Link to="/guia" className="press flex items-center gap-1 rounded-full bg-black/40 px-3 py-1.5 text-xs font-semibold text-white backdrop-blur">{isAndroid ? <Breu className="w-8" /> : <BookOpen size={14} />}Guia</Link>
      </div>
      <div className="absolute inset-x-0 bottom-0 animate-rise px-4 pb-4" key={'t' + a.id}>
        <p className="text-[11px] font-bold uppercase tracking-widest text-accent-400">{a.type === 'movie' ? 'Filme em alta' : 'Série em alta'}</p>
        <h1 className="mt-1 line-clamp-2 text-3xl font-black leading-tight">{a.name}</h1>
        <p className="mt-1 line-clamp-2 text-xs text-muted">{[a.releaseInfo, a.imdbRating ? `★ ${a.imdbRating}` : ''].filter(Boolean).join(' · ')}{a.description ? ' · ' + a.description : ''}</p>
        <div className="mt-3 flex gap-2">
          <Link to={titleLink(a)} className={btn + ' flex-1'}><Play size={17} className="fill-current" />Assistir</Link>
          <button aria-pressed={saved} className={btnGhost} onClick={() => toggleList({ ref: refOf(a), title: a.name, cover: a.poster, banner: a.background })}>
            {saved ? <Check size={17} /> : <Plus size={17} />}Minha lista
          </button>
        </div>
        <div className="reel-controls mt-3 flex justify-center gap-1.5">
          {withArt.map((x, j) => <button key={x.id} aria-label={x.name} onClick={() => { setI(j); if (isAndroid) setPaused(true) }} aria-current={j === i % withArt.length} className={`h-1.5 rounded-full transition-all ${j === i % withArt.length ? 'w-5 bg-accent-500' : 'w-1.5 bg-fg/30'}`} />)}
          {isAndroid && withArt.length > 1 && <button className="play-reel" onClick={() => setPaused(!paused)} aria-label={paused ? 'Reproduzir destaques' : 'Pausar destaques'}>
            {paused ? <Play size={15} /> : <Pause size={15} />}
          </button>}
        </div>
      </div>
    </div>
  )
}

/** Continuar assistindo: de onde parou em cada filme ou série. */
function ContinueRow() {
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const items = Object.values(history).sort((a, b) => b.updated - a.updated).slice(0, 15)
  if (!items.length) return null
  return (
    <Row title="Continuar assistindo">
      {items.map((p) => {
        const [type, id] = p.ref.split('|')
        const pct = p.duration ? Math.min(100, (p.position / p.duration) * 100) : 0
        return (
          <div key={p.ref} className="relative w-[58vw] max-w-[260px] shrink-0">
            <Link to={titleLink({ type, id }) + (p.episode != null ? '?continuar=1' : '')} className="press block">
              <div className="relative aspect-video overflow-hidden rounded-xl">
                <Img src={p.banner ?? p.cover} className="h-full w-full" />
                <div className="absolute inset-0 grid place-items-center bg-black/25"><span className="grid h-11 w-11 place-items-center rounded-full bg-black/50 text-white backdrop-blur"><Play size={20} className="ml-0.5 fill-current" /></span></div>
                <div className="absolute inset-x-0 bottom-0 h-1 bg-white/25"><div className="h-full bg-accent-500" style={{ width: `${p.finished ? 100 : pct}%` }} /></div>
              </div>
              <p className="mt-1.5 truncate text-xs font-semibold">{p.title}</p>
              <p className="truncate text-[11px] text-muted">{p.episode != null ? (p.finished ? 'Próximo episódio' : p.episodeTitle ?? `Episódio ${p.episode}`) : p.finished ? 'Visto' : 'Filme'}</p>
            </Link>
            <button aria-label="Tirar de Continuar assistindo" onClick={() => removeProgress(p.ref)} className="absolute right-1.5 top-1.5 rounded-full bg-black/55 p-1 text-white"><X size={13} /></button>
          </div>
        )
      })}
    </Row>
  )
}

/** Recomendações pelo que foi assistido: a mistura e uma fileira para cada título recente. */
function RecsRows() {
  const [rows, setRows] = useState<RecRow[]>([])
  useEffect(() => { recRows().then(setRows).catch(() => setRows([])) }, [])
  return <>{rows.map((r) => (
    <Row key={r.key} title={<>{r.title}{r.subtitle && <span className="mt-0.5 block text-xs font-medium text-muted">{r.subtitle}</span>}</>}>
      {r.items.map((m) => metaPoster(m, false, true))}
    </Row>
  ))}</>
}

/** Categorias para escolher o que assistir: abre todos os títulos do gênero (com a ordem). */
function CategoryRow() {
  const nav = useNavigate()
  const [kind, setKind] = useState<Kind>('movie')
  const list = genres(kind)
  if (!list.length) return null
  return (
    <section className="mt-6">
      <div className="mb-2 flex items-center gap-3 px-4">
        <h2 className="text-[17px] font-bold">Explorar por categoria</h2>
        <Chip on={kind === 'movie'} onClick={() => setKind('movie')}>Filmes</Chip>
        <Chip on={kind === 'series'} onClick={() => setKind('series')}>Séries</Chip>
      </div>
      <div className="no-scrollbar flex gap-2 overflow-x-auto px-4 pb-1">
        {list.map((g) => <Chip key={g} onClick={() => nav(browseLink({ type: kind, catalog: 'tmdb.top', genre: g, title: g }))}>{g}</Chip>)}
      </div>
    </section>
  )
}

function CatalogRow({ r }: { r: RowDef }) {
  const [items, setItems] = useState<MetaPreview[]>()
  const [failed, setFailed] = useState(false)
  useEffect(() => { rowPage(r).then(setItems).catch(() => setFailed(true)) }, [r.key]) // eslint-disable-line react-hooks/exhaustive-deps
  if (failed || (items && !items.length)) return null
  return <Row title={r.title} loading={!items} more={browseLink(r)}>{items?.map((m) => metaPoster(m))}</Row>
}

/** Fileira de um catálogo de outro addon instalado. */
function AddonRow({ i }: { i: number }) {
  const c = catalogs()[i]
  const [items, setItems] = useState<MetaPreview[]>()
  const [failed, setFailed] = useState(false)
  useEffect(() => { catalog(c.addon, c.catalog).then((m) => setItems(m.slice(0, 20))).catch(() => setFailed(true)) }, [c.addon.url, c.catalog.id]) // eslint-disable-line react-hooks/exhaustive-deps
  if (failed || (items && !items.length)) return null
  return (
    <Row title={<>{c.catalog.name ?? c.catalog.id}<span className="ml-2 text-xs font-medium text-muted">{c.addon.manifest.name}</span></>} loading={!items}
      more={browseLink({ type: c.catalog.type as RowDef['type'], catalog: c.catalog.id, title: c.catalog.name ?? c.catalog.id })}>
      {items?.map((m) => metaPoster(m))}
    </Row>
  )
}

export default function Home() {
  const tmdb = !!findCatalog('movie', 'tmdb.trending')
  const [hero, setHero] = useState<MetaPreview[]>([])
  const [error, setError] = useState<string>()
  useEffect(() => {
    if (!tmdb) return
    Promise.all([rowPage(ROWS[0]), rowPage(ROWS[1]).catch(() => [])])
      .then(([m, s]) => setHero(m.slice(0, 4).flatMap((x, i) => (s[i] ? [x, s[i]] : [x]))))
      .catch((e) => setError((e as Error).message))
  }, [tmdb])
  // catálogos dos outros addons (o do TMDB já está nas fileiras acima)
  const others = catalogs().map((c, i) => ({ c, i })).filter(({ c }) => c.addon.manifest.id !== 'tmdb-addon' && (c.catalog.type === 'movie' || c.catalog.type === 'series'))
  return (
    <div className="animate-fade">
      {error ? <div className="safe-top p-4 pt-10"><Notice text={`Não deu para carregar o catálogo: ${error}. Confira a internet.`} /></div>
        : tmdb ? <Hero items={hero} />
        : <div className="safe-top p-4 pt-10"><Notice text="O catálogo vem do addon The Movie Database. Ele foi removido: reinstale na aba Addons (sugestões)." action={<Link to="/addons" className={btnGhost}>Abrir Addons</Link>} /></div>}
      <UpdateBanner />
      <ContinueRow />
      <RecsRows />
      {tmdb && <CategoryRow />}
      {tmdb && ROWS.map((r) => <CatalogRow key={r.key} r={r} />)}
      {others.slice(0, 8).map(({ i }) => <AddonRow key={i} i={i} />)}
      <p className="px-4 pb-4 pt-8 text-center text-[11px] text-muted">Catálogo: The Movie Database · Vídeos: seus addons</p>
    </div>
  )
}
