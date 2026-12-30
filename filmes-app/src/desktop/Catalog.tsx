import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Info, Play } from 'lucide-react'
import { meta, type Addon, type Meta, type MetaPreview } from '../lib/addons'
import { browseLink, findCatalog, genres, ROWS, rowPage, type Kind, type RowDef } from '../lib/catalog'
import { HISTORY_KEY, LIST_KEY, removeProgress, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { rows as recRows, type RecRow } from '../lib/recs'
import { titleLink } from '../components/cards'
import { ListIcon } from '../components/motion'
import { Chip, Notice } from '../components/ui'
import { Card, previewOf, primary, secondary, Strip, WideCard } from './parts'

// o que já foi carregado fica guardado: voltar de um título não busca de novo nem perde o lugar
const cache = new Map<string, MetaPreview[]>()
const memory = new Map<string, { hero?: MetaPreview; scroll: number }>()

function CatalogRow({ r, onFocus, onFirst }: { r: RowDef; onFocus: (m: MetaPreview) => void; onFirst?: (m: MetaPreview) => void }) {
  const [items, setItems] = useState(cache.get(r.key))
  const [failed, setFailed] = useState(false)
  const busy = useRef(false)
  useEffect(() => {
    if (!cache.has(r.key)) rowPage(r).then((l) => { cache.set(r.key, l); setItems(l) }).catch(() => setFailed(true))
  }, [r.key]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { if (items?.[0]) onFirst?.(items[0]) }, [items]) // eslint-disable-line react-hooks/exhaustive-deps
  const more = () => {
    if (busy.current || !items) return
    busy.current = true
    rowPage(r, items.length).then((l) => {
      const fresh = l.filter((x) => !items.some((y) => y.id === x.id))
      if (!fresh.length) return
      const all = [...items, ...fresh]
      cache.set(r.key, all); setItems(all); busy.current = false
    }).catch(() => { busy.current = false })
  }
  if (failed || (items && !items.length)) return null
  return (
    <Strip title={r.title} onEnd={more}>
      {items ? items.map((m) => <Card key={m.id} m={m} onFocus={onFocus} />)
        : Array.from({ length: 8 }, (_, i) => <div key={i} className="shimmer aspect-[2/3] w-[140px] shrink-0 rounded-xl" />)}
    </Strip>
  )
}

/** O título que está na tela: só troca quando a arte nova já baixou, para o facho nunca revelar um quadro vazio. */
function useReady(next?: MetaPreview) {
  const [m, setM] = useState(next)
  useEffect(() => {
    const art = next?.background ?? next?.poster
    if (!art) { setM(next); return }
    const img = new Image()
    const show = () => { clearTimeout(late); setM(next) }
    const late = setTimeout(show, 1200)
    img.onload = img.onerror = show
    img.src = art
    return () => { clearTimeout(late); img.onload = img.onerror = null }
  }, [next?.type, next?.id]) // eslint-disable-line react-hooks/exhaustive-deps
  return m
}

/** A arte de trás: a nova entra num facho de luz por cima da anterior. */
function Stage({ id, src }: { id: string; src?: string }) {
  const [layers, setLayers] = useState<{ id: string; src: string; beam: boolean }[]>([])
  useEffect(() => {
    if (src) setLayers((l) => (l[l.length - 1]?.src === src ? l : [...l.slice(-1), { id, src, beam: l.length > 0 && l[l.length - 1].id !== id }]))
  }, [id, src])
  return (
    <div className="absolute inset-0 -z-20 overflow-hidden" aria-hidden="true">
      {layers.map((x) => <div key={x.id + x.src} className={x.beam ? 'beam-in' : 'absolute inset-0'}><img src={x.src} alt="" className="h-full w-full object-cover" /></div>)}
      {layers.length > 1 && layers[1].beam && <span key={layers[1].id} className="beam-light" />}
    </div>
  )
}

/** Destaque: logotipo (ou nome), notas, sinopse e ações do título em foco. */
function Hero({ m: next }: { m?: MetaPreview }) {
  const m = useReady(next)
  const [full, setFull] = useState<Meta>()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  useEffect(() => {
    setFull(undefined)
    if (!m) return
    let alive = true
    meta(m.type, m.id).then((x) => alive && setFull(x)).catch(() => undefined)
    return () => { alive = false }
  }, [m?.type, m?.id]) // eslint-disable-line react-hooks/exhaustive-deps
  if (!m) return <div className="hero shimmer" />
  const d = { ...m, ...full }
  const ref = `${m.type}|${m.id}`
  const p = history[ref]
  const saved = mylist.some((x) => x.ref === ref)
  return (
    <div className="hero">
      <Stage id={ref} src={m.background ?? full?.background ?? m.poster} />
      <div className="hero-shade absolute inset-0 -z-10" />
      <h1 className="beam-title display text-5xl"><span key={ref} className="line-clamp-2">{d.name}</span></h1>
      <div key={'f' + ref} className="animate-fade mt-2.5 flex flex-wrap items-center gap-2.5 text-sm text-muted">
        <span className="rounded-full bg-accent-500 px-2.5 py-0.5 text-xs font-semibold text-onaccent">{m.type === 'movie' ? 'Filme' : 'Série'}</span>
        {d.imdbRating && <span className="font-bold text-yellow-400">IMDb ★ {d.imdbRating}</span>}
        {d.releaseInfo && <span>{d.releaseInfo}</span>}
        {!!d.genres?.length && <span>{d.genres.slice(0, 3).join(' · ')}</span>}
      </div>
      {d.description && <p className="hero-text mt-2 line-clamp-3 text-sm leading-5 text-fg/85">{d.description}</p>}
      <div className="mt-3.5 flex gap-3">
        <Link to={titleLink(m) + (p ? '?continuar=1' : '')} className={primary}><Play size={17} className="fill-current" />{p ? 'Continuar' : 'Assistir'}</Link>
        <Link to={titleLink(m)} className={secondary}><Info size={17} />Detalhes</Link>
        <button className={secondary + ' px-3'} title={saved ? 'Tirar da minha lista' : 'Pôr na minha lista'} onClick={() => toggleList({ ref, title: d.name, cover: d.poster, banner: d.background })}>
          <ListIcon on={saved} size={17} />
        </button>
      </div>
    </div>
  )
}

/** Início (sem {@code kind}), Filmes e Séries: o destaque fica parado em cima e as fileiras rolam embaixo. */
export default function Catalog({ kind }: { kind?: Kind }) {
  const key = kind ?? 'home'
  const nav = useNavigate()
  const saved = memory.get(key) ?? { scroll: 0 }
  const [focus, setFocus] = useState(saved.hero)
  const [hero, setHero] = useState(saved.hero)
  const scroller = useRef<HTMLDivElement>(null)
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [recs, setRecs] = useState<RecRow[]>([])
  useStored<Addon[]>('filmes.addons.v1', []) // redesenha quando os addons padrão terminam de instalar
  const tmdb = !!findCatalog('movie', 'tmdb.trending')
  const rows = kind ? ROWS.filter((r) => r.type === kind) : ROWS
  const cont = kind ? [] : Object.values(history).sort((a, b) => b.updated - a.updated).slice(0, 20)

  // a arte só troca quando o mouse para um instante num cartaz
  useEffect(() => {
    const t = setTimeout(() => setHero(focus), 250)
    return () => clearTimeout(t)
  }, [focus])
  useEffect(() => { memory.set(key, { hero, scroll: scroller.current?.scrollTop ?? 0 }) }, [key, hero])
  useEffect(() => { if (scroller.current) scroller.current.scrollTop = saved.scroll }, []) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { if (!kind) recRows().then(setRecs).catch(() => undefined) }, [kind])

  if (!tmdb) return <div className="mx-auto max-w-xl pt-24"><Notice text="O catálogo vem do addon The Movie Database. Ele foi removido: reinstale em Addons." action={<Link to="/addons" className={secondary}>Abrir Addons</Link>} /></div>

  const first = (m: MetaPreview) => { setFocus((f) => f ?? m); setHero((h) => h ?? m) }
  return (
    <div data-home className="flex h-[calc(100vh-56px)] flex-col">
      <Hero m={hero} />
      <div data-group ref={scroller} className="min-h-0 flex-1 overflow-y-auto pb-24 pt-1" onScroll={(e) => memory.set(key, { hero, scroll: e.currentTarget.scrollTop })}>
        {!!cont.length && <Strip title="Continuar assistindo">{cont.map((p) => <WideCard key={p.ref} p={p} onFocus={setFocus} onRemove={() => removeProgress(p.ref)} />)}</Strip>}
        {!kind && !!mylist.length && <Strip title="Minha lista">{mylist.map((s) => <Card key={s.ref} m={previewOf(s.ref, s.title, s.cover, s.banner)} onFocus={setFocus} />)}</Strip>}
        {recs.map((r) => <Strip key={r.key} title={r.title} sub={r.subtitle}>{r.items.map((m) => <Card key={m.type + m.id} m={m} onFocus={setFocus} />)}</Strip>)}
        {kind && (
          <div className="no-scrollbar mb-3 flex gap-2 overflow-x-auto px-8 py-1">
            {genres(kind).map((g) => <Chip key={g} onClick={() => nav(browseLink({ type: kind, catalog: 'tmdb.top', genre: g, title: g }))}>{g}</Chip>)}
          </div>
        )}
        {rows.map((r, i) => <CatalogRow key={r.key} r={r} onFocus={setFocus} onFirst={i === 0 ? first : undefined} />)}
      </div>
    </div>
  )
}
