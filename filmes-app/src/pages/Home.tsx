import { isAndroid } from '../lib/native'
import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { BookOpen, Pause, Play, X } from 'lucide-react'
import { animate, reduced, TIME } from '../../../shared/motion'
import { offsetOf, Reel } from '../../../shared/reel'
import { ListIcon, useClock, useOnScreen } from '../components/motion'
import { catalog, catalogs, type Addon, type MetaPreview } from '../lib/addons'
import { browseLink, findCatalog, genres, ROWS, rowPage, type Kind, type RowDef } from '../lib/catalog'
import { HISTORY_KEY, LIST_KEY, removeProgress, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { metaPoster, Row, titleLink } from '../components/cards'
import { btn, btnGhost, Chip, Img, Notice } from '../components/ui'
import { UpdateBanner } from '../components/Update'
import { Breu } from '../components/Breu'
import { rows as recRows, type RecRow } from '../lib/recs'

const refOf = (m: Pick<MetaPreview, 'type' | 'id'>) => `${m.type}|${m.id}`

/**
 * A luz da sala: a capa borrada, que cobre a arte de baixo para cima. É desenhada uma vez só, pequena e já com o degradê;
 * esticada continua lisa. Em CSS (blur e mask) o celular refazia tudo isso a cada quadro do arrasto.
 */
const Light = memo(function Light({ src, on }: { src: string; on: boolean }) {
  const ref = useRef<HTMLCanvasElement>(null)
  useEffect(() => {
    const im = new Image()
    im.onload = () => {
      const c = ref.current?.getContext('2d')
      if (!c) return
      const { width: w, height: h } = c.canvas, s = Math.max(w / im.naturalWidth, h / im.naturalHeight) * 1.24
      c.globalCompositeOperation = 'source-over'
      c.filter = 'blur(3px) saturate(1.5)'
      c.drawImage(im, (w - im.naturalWidth * s) / 2, (h - im.naturalHeight * s) / 2, im.naturalWidth * s, im.naturalHeight * s)
      c.filter = 'none'
      c.globalCompositeOperation = 'destination-in'
      const g = c.createLinearGradient(0, 0, 0, h)
      g.addColorStop(0.46, 'transparent'); g.addColorStop(0.88, '#000')
      c.fillStyle = g
      c.fillRect(0, 0, w, h)
    }
    im.src = src
    return () => { im.onload = null }
  }, [src])
  return <canvas ref={ref} width={48} height={64} data-on={on || undefined} />
})

/** Só escreve o estilo que mudou desde o quadro anterior. */
const written = new WeakMap<Element, Record<string, string>>()
function put(el: HTMLElement, styles: Record<string, string>) {
  let was = written.get(el)
  if (!was) written.set(el, was = {})
  for (const k in styles) if (was[k] !== styles[k]) (el.style as unknown as Record<string, string>)[k] = was[k] = styles[k]
}

/**
 * Destaque do topo: filmes e séries em alta. A arte segue o dedo, solta numa mola e troca sozinha a cada 7 segundos; na
 * parte de baixo a luz da sala pega as cores da capa.
 */
function Hero({ items }: { items: MetaPreview[] }) {
  const [position, setPosition] = useState(0)   // sem limite: o resto da divisão diz qual é o título
  const [paused, setPaused] = useState(reduced)
  const [held, setHeld] = useState(false)
  const [touches, setTouches] = useState(0)
  const root = useRef<HTMLDivElement>(null)
  const stage = useRef<HTMLDivElement>(null)
  const text = useRef<HTMLDivElement>(null)
  const fill = useRef<HTMLElement>(null)
  const swiped = useRef(false)
  const at = useRef(0)
  at.current = position
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const shown = items.filter((a) => a.background).slice(0, 7)
  const n = shown.length

  const paint = useCallback((r: Reel) => {
    const arts = stage.current?.children as HTMLCollectionOf<HTMLElement> | undefined
    if (!arts || !n) return
    for (let j = 0; j < arts.length; j++) {
      const d = offsetOf(j, r.position, n), far = Math.abs(d)
      if (far >= 1) { put(arts[j], { visibility: 'hidden' }); continue }
      put(arts[j], { visibility: '', transform: `translateX(${(d * 100).toFixed(2)}%)` })
      // a imagem anda menos que o quadro dela
      put(arts[j].firstElementChild as HTMLElement, { transform: `translateX(${(-d * 32).toFixed(2)}%) scale(1.05)` })
    }
    if (text.current) {
      const d = at.current - r.position
      put(text.current, { transform: d ? `translateX(${(d * 46).toFixed(2)}%)` : '', opacity: Math.max(0, 1 - Math.abs(d) * 1.9).toFixed(3) })
    }
  }, [n])
  const draw = useRef(paint)
  draw.current = paint
  const reel = useRef<Reel>()
  reel.current ??= new Reel((r) => draw.current(r))
  useLayoutEffect(() => { paint(reel.current!) }, [paint, position])
  useEffect(() => () => reel.current?.stop(), [])

  const moveTo = (p: number, velocity?: number) => {
    setPosition(p); setTouches((t) => t + 1)
    if (velocity === undefined) reel.current!.to(p, 0, reduced())
    if (reduced()) [stage.current, text.current].forEach((el) => el && animate(el, []))
  }
  const visible = useOnScreen(root, n)
  const running = n > 1 && !paused && !held && visible
  useClock(fill, { ms: TIME.reel, cycle: `${position}|${touches}|${paused}|${held}|${visible}|${n}`, running, onDone: () => moveTo(position + 1) })

  if (!n) return <div className="shimmer h-[56vh] max-h-[460px]" />
  const current = ((position % n) + n) % n
  const a = shown[current]
  const saved = mylist.some((x) => x.ref === refOf(a))
  const down = (e: React.PointerEvent<HTMLDivElement>) => {
    swiped.current = false
    if (!e.isPrimary) return
    setHeld(true)
    if (n > 1) reel.current!.down(e.clientX, e.clientY, e.currentTarget.offsetWidth)
  }
  const move = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.isPrimary && reel.current!.move(e.clientX, e.clientY, !reduced())) { swiped.current = true; e.currentTarget.setPointerCapture(e.pointerId) }
  }
  const up = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!e.isPrimary) return
    setHeld(false)
    const to = reel.current!.up(e.clientX, e.type !== 'pointerup', !reduced())
    if (to != null) moveTo(to, 0)
  }
  return (
    <div ref={root} className="cinema relative h-[56vh] max-h-[460px] touch-pan-y overflow-hidden" onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}
      onDragStart={(e) => e.preventDefault()} onClickCapture={(e) => { if (swiped.current) { e.preventDefault(); e.stopPropagation(); swiped.current = false } }}>
      <div ref={stage} className="cinema-art">{shown.map((x) => <div key={x.id}><Img src={x.background} className="h-full w-full" /></div>)}</div>
      <div className="cinema-light" aria-hidden="true">{shown.map((x, j) => <Light key={x.id} src={(x.poster ?? x.background)!} on={j === current} />)}</div>
      <div className="fade-bottom pointer-events-none absolute inset-0" />
      <div className="safe-top absolute inset-x-0 top-0 flex items-center justify-end px-4 pt-3">
        <Link to="/guia" className="press flex items-center gap-1 rounded-full bg-black/55 px-3 py-1.5 text-xs font-semibold text-white">{isAndroid ? <Breu className="w-8" /> : <BookOpen size={14} />}Guia</Link>
      </div>
      <div className="cinema-text absolute inset-x-0 bottom-0 px-4 pb-4">
        <div ref={text}>
          <p className="text-[11px] font-bold uppercase tracking-widest text-accent-400">{a.type === 'movie' ? 'Filme em alta' : 'Série em alta'}</p>
          <h1 className="mt-1 line-clamp-2 text-3xl font-black leading-tight">{a.name}</h1>
          <p className="mt-1 line-clamp-2 text-xs text-muted">{[a.releaseInfo, a.imdbRating ? `★ ${a.imdbRating}` : ''].filter(Boolean).join(' · ')}{a.description ? ' · ' + a.description : ''}</p>
        </div>
        <div className="mt-3 flex gap-2">
          <Link to={titleLink(a)} className={btn + ' flex-1'}><Play size={17} className="fill-current" />Assistir</Link>
          <button aria-pressed={saved} className={btnGhost} onClick={() => toggleList({ ref: refOf(a), title: a.name, cover: a.poster, banner: a.background })}>
            <ListIcon on={saved} size={17} />Minha lista
          </button>
        </div>
        {n > 1 && (
          <div className="reel-controls mt-3 flex justify-center">
            {shown.map((x, j) => <button key={x.id} aria-label={x.name} aria-current={j === current} onClick={() => moveTo(position + offsetOf(j, position, n))}><span>{j === current && <i ref={fill} />}</span></button>)}
            <button className="play-reel" onClick={() => setPaused(!paused)} aria-label={paused ? 'Reproduzir destaques' : 'Pausar destaques'}>{paused ? <Play size={15} /> : <Pause size={15} />}</button>
          </div>
        )}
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
                <div className="absolute inset-0 grid place-items-center bg-black/25"><span className="grid h-11 w-11 place-items-center rounded-full bg-black/60 text-white"><Play size={20} className="ml-0.5 fill-current" /></span></div>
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
  useStored<Addon[]>('filmes.addons.v1', []) // redesenha quando os addons padrão terminam de instalar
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
    <div data-home className="animate-fade">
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
