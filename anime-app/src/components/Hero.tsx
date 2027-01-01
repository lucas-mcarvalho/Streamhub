import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Bookmark, ChevronLeft, ChevronRight, Play, Star } from 'lucide-react'
import { reduced } from '../../../shared/motion'
import { details, genrePt, isMovie, mapping, synopsisPt, type Anime } from '../lib/anilist'
import { useClock, useOnScreen } from './motion'
import { isDesktop } from '../lib/native'
import { getSettings, HISTORY_KEY, LIST_KEY, toggleList, useStored, type Progress, type Saved } from '../lib/store'

// recortes guardados pelo carrossel antigo
if ('caches' in window) caches.delete('recorte-1').catch(() => undefined)

const SHOWN = 6
const EACH = 8000
type Slide = { a: Anime; art?: string; logo?: string }
/** O destaque onde a pessoa estava: voltar ao Início continua dele. */
let last = 0

/** Os animes em alta que têm arte grande; as temporadas de uma mesma série usam a mesma arte, então só a primeira entra. */
async function pick(items: Anime[]): Promise<Slide[]> {
  const all = await Promise.all(items.slice(0, 16).map(async (a): Promise<Slide> => {
    const m = await mapping(a.id)
    return { a, art: m.fanart, logo: m.logo }
  }))
  const seen = new Set<string>()
  const big = all.filter((s) => s.art && !seen.has(s.art) && seen.add(s.art))
  return [...big, ...all.filter((s) => !s.art && s.a.banner).map((s) => ({ ...s, art: s.a.banner }))].slice(0, SHOWN)
}

async function synopsis(id: number) {
  const d = await details(id)
  return getSettings().translate ? synopsisPt(d).catch(() => d.description) : d.description
}

/** O mesmo destaque nos dois: o estilo do computador fica em desktop/desktop.css e o do celular em index.css. */
const HERO = isDesktop ? 'hero' : 'hero phone'
/** Quanto arrastar para trocar, em px: no toque basta menos que com o mouse. */
const SWIPE = isDesktop ? 60 : 36

/**
 * Destaque do Início: um anime por vez em toda a largura, trocando sozinho. Passa pelas barras, arrastando e, no
 * computador, pelas setas. No celular, tocar na arte ou no texto abre o anime.
 */
export default function Hero({ items }: { items?: Anime[] }) {
  const nav = useNavigate()
  const [slides, setSlides] = useState<Slide[]>()
  const [i, setI] = useState(last)
  const [texts, setTexts] = useState<Record<number, string | undefined>>({})
  const [noLogo, setNoLogo] = useState<Record<number, boolean>>({})
  const [focus, setFocus] = useState(false)
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const root = useRef<HTMLElement>(null)
  const bar = useRef<HTMLElement>(null)
  const from = useRef<number>()
  const swiped = useRef(false)
  useEffect(() => {
    let live = true
    if (items) pick(items).then((s) => live && setSlides(s))
    return () => { live = false }
  }, [items])

  const n = slides?.length ?? 0
  const at = n ? i % n : 0
  const go = (j: number) => { last = (j + n) % n; setI(last) }
  const visible = useOnScreen(root, n)
  useClock(bar, { ms: EACH, cycle: `${at}|${n}`, running: n > 1 && visible && !focus && !reduced(), onDone: () => go(at + 1) })

  const id = slides?.[at]?.a.id
  useEffect(() => {
    if (!id) return
    let live = true
    synopsis(id).then((t) => live && setTexts((o) => ({ ...o, [id]: t }))).catch(() => undefined)
    return () => { live = false }
  }, [id])

  if (!slides) return <section data-guide="carrossel" className={HERO + ' shimmer'} />
  if (!n) return null
  const { a, logo } = slides[at]
  const ref = 'anilist:' + a.id
  const saved = mylist.some((x) => x.ref === ref)
  const seen = history[ref]
  const ep = seen?.episode == null ? 1 : seen.finished ? seen.episode + 1 : seen.episode
  const soon = a.status === 'NOT_YET_RELEASED'
  return (
    <section ref={root} data-guide="carrossel" aria-label="Em alta agora" className={HERO}
      onFocus={(e) => setFocus(e.target.matches(':focus-visible'))} onBlur={() => setFocus(false)}
      onPointerDown={(e) => { swiped.current = false; from.current = (e.target as Element).closest('button, a') ? undefined : e.clientX }}
      onPointerUp={(e) => { const d = e.clientX - (from.current ?? e.clientX); from.current = undefined; if (n > 1 && Math.abs(d) > SWIPE) { swiped.current = true; go(at + (d < 0 ? 1 : -1)) } }}
      onPointerCancel={() => { from.current = undefined }}
      onClick={(e) => { if (!isDesktop && !swiped.current && !(e.target as Element).closest('button, a')) nav(`/anime/${a.id}`, { state: { preview: a } }) }}>
      {/* a próxima arte já fica carregada, para a troca não piscar */}
      {slides.map((s, j) => (j === at || j === (at + 1) % n || j === (at + n - 1) % n) && <img key={s.a.id} src={s.art} alt="" draggable={false} className="hero-art" data-on={j === at || undefined} />)}
      <div className="hero-shade" />
      <div key={a.id} className="hero-text">
        {logo && !noLogo[a.id]
          ? <h2><img src={logo} alt={a.title} draggable={false} className="hero-logo" onError={() => setNoLogo((o) => ({ ...o, [a.id]: true }))} /></h2>
          : <h2 className="hero-name display line-clamp-2 text-5xl">{a.title}</h2>}
        <p className="hero-meta">
          {!!a.score && <span className="inline-flex items-center gap-1"><Star size={13} className="fill-current text-amber-400" />{a.score.toFixed(1).replace('.', ',')}</span>}
          {!!a.year && <span>{a.year}</span>}
          <span>{a.genres.slice(0, 5).map(genrePt).join(', ')}</span>
        </p>
        <p className="hero-plot">{texts[a.id]}</p>
        <div className="hero-actions mt-7 flex items-center gap-2.5">
          <button data-guide="assistir" className="hero-play" onClick={() => nav(`/anime/${a.id}` + (soon || isMovie(a) ? '' : `?ep=${ep}`), { state: { preview: a } })}><Play size={20} strokeWidth={2.4} />{soon ? 'Ver Detalhes' : 'Assistir Agora'}</button>
          <button className="hero-save" aria-pressed={saved} aria-label={saved ? 'Tirar da minha lista' : 'Pôr na minha lista'} title={saved ? 'Tirar da minha lista' : 'Pôr na minha lista'} onClick={() => toggleList({ ref, title: a.title, cover: a.cover, banner: a.banner })}>
            <Bookmark size={19} className={saved ? 'fill-current' : ''} />
          </button>
        </div>
      </div>
      {n > 1 && <>
        <div className="hero-bars">
          {slides.map((s, j) => <button key={s.a.id} aria-label={`Destaque: ${s.a.title}`} aria-current={j === at} onClick={() => go(j)}><span>{j === at && <i ref={bar} />}</span></button>)}
        </div>
        {isDesktop && <>
          <button aria-label="Destaque anterior" className="hero-arrow left-1" onClick={() => go(at - 1)}><ChevronLeft size={38} strokeWidth={2.6} /></button>
          <button aria-label="Próximo destaque" className="hero-arrow right-1" onClick={() => go(at + 1)}><ChevronRight size={38} strokeWidth={2.6} /></button>
        </>}
      </>}
      {!isDesktop && <Link to="/explorar/trending" className="hero-all">Ver tudo</Link>}
    </section>
  )
}
