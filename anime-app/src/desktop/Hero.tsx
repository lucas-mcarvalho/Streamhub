import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode, type RefObject } from 'react'
import { useNavigate } from 'react-router-dom'
import { Info, Play } from 'lucide-react'
import { useCuts, type Cut as Figure } from '../recorte'
import { launch } from '../../../shared/flight'
import { animate, growFrames, reduced, TIME, type Box } from '../../../shared/motion'
import { genrePt, type Anime } from '../lib/anilist'
import { LIST_KEY, toggleList, useStored, type Saved } from '../lib/store'
import { Letters, ListIcon, useClock, useOnScreen } from '../components/motion'
import { Img } from '../components/ui'
import { primary, secondary } from './parts'

const SHOWN = 5
/** O destaque onde a pessoa estava: voltar ao Início continua dele. */
let last = 0
/** "Assistir" abriu o anime no lugar: ao voltar, as fileiras sobem de novo. */
let opened = false

/** As camadas marcadas com data-depth seguem o mouse, cada uma na sua velocidade (em pixels no canto da tela). */
function useParallax(box: RefObject<HTMLElement>, ready = true) {
  useEffect(() => {
    const el = box.current
    if (!el || reduced()) return
    let id = 0, x = 0, y = 0, tx = 0, ty = 0
    const step = () => {
      x += (tx - x) * 0.12; y += (ty - y) * 0.12
      el.querySelectorAll<HTMLElement>('[data-depth]').forEach((l) => {
        const d = Number(l.dataset.depth)
        l.style.transform = `translate3d(${(x * d).toFixed(2)}px,${(y * d * 0.6).toFixed(2)}px,0)`
      })
      id = Math.abs(tx - x) + Math.abs(ty - y) > 0.002 ? requestAnimationFrame(step) : 0
    }
    const go = (nx: number, ny: number) => { tx = nx; ty = ny; if (!id) id = requestAnimationFrame(step) }
    const move = (e: PointerEvent) => {
      if (e.pointerType !== 'mouse') return
      const r = el.getBoundingClientRect()
      go(((e.clientX - r.left) / r.width) * 2 - 1, ((e.clientY - r.top) / r.height) * 2 - 1)
    }
    const leave = () => go(0, 0)
    el.addEventListener('pointermove', move)
    el.addEventListener('pointerleave', leave)
    return () => { cancelAnimationFrame(id); el.removeEventListener('pointermove', move); el.removeEventListener('pointerleave', leave) }
  }, [box, ready])
}

/** Fundo (banner), arte (a capa) e sombra de um anime. */
function Slide({ a, front, cut }: { a: Anime; front?: RefObject<HTMLDivElement>; cut?: Figure | null }) {
  // o personagem sai da moldura depois que o corte diagonal termina
  const [out, setOut] = useState(false)
  useEffect(() => {
    if (!cut || !front) return setOut(false)
    const t = setTimeout(() => setOut(true), TIME.enter)
    return () => clearTimeout(t)
  }, [cut, front])
  return (
    <div ref={front} className="hero-slide">
      <div data-depth="-10" className="hero-bg"><Img src={a.banner ?? a.cover} className="h-full w-full" /></div>
      <div className="hero-shade absolute inset-0" />
      {a.cover && (
        <div data-depth="-26" className="hero-art">
          <div className="hero-cover pop" data-cut={!!cut || undefined} data-pop={out || undefined} style={cut ? { '--top': cut.top } as CSSProperties : undefined}>
            <span className="pop-shadow" />
            <span className="pop-frame"><Img src={a.cover} className="h-full w-full" /></span>
            {cut && <img className="pop-out" src={cut.src} alt="" />}
          </div>
        </div>
      )}
    </div>
  )
}

export const heroMeta = (a: Anime) => [a.score ? `★ ${a.score.toFixed(1).replace('.', ',')}` : '', a.year, a.genres.slice(0, 3).map(genrePt).join(' · ')].filter(Boolean).join('  ·  ')

/** O destaque parado de um só anime: o topo da página que abre no lugar das fileiras. {@code scroll}: quanto o Início tinha rolado. */
export function HeroStage({ a, scroll = 0, children }: { a: Anime; scroll?: number; children: ReactNode }) {
  const box = useRef<HTMLDivElement>(null)
  useParallax(box)
  useLayoutEffect(() => { if (scroll > 0 && box.current) animate(box.current, [{ transform: `translateY(${-scroll}px)` }, { transform: 'none' }]) }, []) // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <div ref={box} className="hero">
      <Slide a={a} />
      <div data-depth="6" className="hero-text-box">
        <h1 className="display line-clamp-2 text-5xl">{a.title}</h1>
        <p className="mt-2 text-sm text-muted">{heroMeta(a)}</p>
        <div className="mt-4 flex gap-3">{children}</div>
      </div>
    </div>
  )
}

/** As fileiras continuam na tela só como imagem e descem, enquanto a página do anime já aparece por baixo. */
function dropRows(rows: HTMLElement | null) {
  if (!rows || reduced()) return
  const r = rows.getBoundingClientRect()
  const ghost = rows.cloneNode(true) as HTMLElement
  ghost.setAttribute('aria-hidden', 'true')
  ghost.inert = true
  ghost.querySelectorAll('[id],[data-guide]').forEach((e) => { e.removeAttribute('id'); e.removeAttribute('data-guide') })
  const frame = document.createElement('div')
  frame.style.cssText = `position:fixed;left:${r.left}px;top:${r.top}px;width:${r.width}px;height:${Math.max(0, innerHeight - r.top)}px;overflow:hidden;pointer-events:none;z-index:20`
  frame.append(ghost)
  document.body.append(frame)
  // a rolagem de cada fileira não vem na cópia
  const from = rows.querySelectorAll('.no-scrollbar'), to = ghost.querySelectorAll('.no-scrollbar')
  from.forEach((e, i) => { to[i].scrollLeft = e.scrollLeft })
  animate(frame, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(45vh)', opacity: 0 }], { duration: TIME.fly, easing: 'cubic-bezier(.5,0,.8,.4)', out: true }).onfinish = () => frame.remove()
}

/** Voltou do anime aberto pelo destaque: as fileiras sobem para o lugar. */
export function useRowsReturn(rows: RefObject<HTMLElement>) {
  useLayoutEffect(() => {
    if (opened && rows.current) animate(rows.current, [{ transform: 'translateY(30vh)', opacity: 0 }, { transform: 'none', opacity: 1 }])
    opened = false
  }, [rows])
}

type Cut = { kind: 'cut' } | { kind: 'grow'; from: Box }

/**
 * Destaque: os animes em alta, trocando a cada 8 segundos num corte diagonal de mangá. Embaixo, as miniaturas; clicar
 * numa delas a faz crescer até virar o destaque. {@code rows}: as fileiras, que descem quando "Assistir" abre o anime.
 */
export default function Hero({ items, rows }: { items: Anime[]; rows: RefObject<HTMLElement> }) {
  const nav = useNavigate()
  const [i, setI] = useState(last)
  const [before, setBefore] = useState<Anime>()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [hover, setHover] = useState(false)
  const [focus, setFocus] = useState(false)
  const root = useRef<HTMLDivElement>(null)
  const box = useRef<HTMLDivElement>(null)
  const front = useRef<HTMLDivElement>(null)
  const bar = useRef<HTMLElement>(null)
  const how = useRef<Cut | null>(null)
  const shown = items.filter((a) => a.banner).slice(0, SHOWN)
  const n = shown.length
  const cuts = useCuts(shown)
  const at = n ? i % n : 0
  const a = shown[at]
  useParallax(box, n > 0)

  const visible = useOnScreen(root, n)
  useClock(bar, { ms: TIME.hero, cycle: `${i}|${n}`, running: n > 1 && !hover && !focus && visible && !reduced(), onDone: () => change((at + 1) % n) })

  const change = (j: number, from?: Box) => {
    if (j === at) return
    how.current = from ? { kind: 'grow', from } : { kind: 'cut' }
    setBefore(a); setI(j); last = j
  }

  useLayoutEffect(() => {
    const el = front.current, cut = how.current
    how.current = null
    if (!el || !cut || !box.current) return
    if (cut.kind === 'grow') {
      const r = box.current.getBoundingClientRect()
      const g = animate(el, growFrames(cut.from, r, 10, 14), { spring: 'thumb' })
      return () => g.cancel()
    }
    // a borda do corte anda da direita para a esquerda; as faixas vão coladas nela
    const S = 18, W = 5
    const poly = (l: number, r: number) => `polygon(${l + S}% 0%, ${r + S}% 0%, ${r}% 100%, ${l}% 100%)`
    const o = { duration: TIME.enter, easing: 'cubic-bezier(.45,.05,.2,1)' }
    const all = [animate(el, [{ clipPath: poly(110, 300) }, { clipPath: poly(-S - 2, 300) }], o)]
    if (!reduced()) box.current.querySelectorAll('.hero-band').forEach((b, k) => {
      const lead = k * W
      all.push(animate(b, [{ opacity: 1, clipPath: poly(110 - lead - W, 110 - lead) }, { opacity: 1, clipPath: poly(-S - 2 - lead - W, -S - 2 - lead) }], o))
    })
    return () => all.forEach((x) => x.cancel())
  }, [i])

  if (!a) return <div className="hero shimmer" />
  const ref = 'anilist:' + a.id
  const saved = mylist.some((x) => x.ref === ref)
  return (
    <div ref={root} onPointerEnter={() => setHover(true)} onPointerLeave={() => setHover(false)}
      onFocus={(e) => setFocus(e.target.matches(':focus-visible'))} onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node)) setFocus(false) }}>
      <div ref={box} className="hero" data-guide="carrossel">
        {before && before.id !== a.id && <Slide key={'antes' + before.id} a={before} />}
        <Slide key={a.id} a={a} front={front} cut={cuts.get(a.cover!)} />
        <div data-depth="6" className="hero-text-box">
          <h1 className="display line-clamp-2 text-5xl"><Letters key={a.id} text={a.title} /></h1>
          <p key={'m' + a.id} className="animate-rise mt-2 text-sm text-muted">{heroMeta(a)}</p>
          <div className="mt-4 flex gap-3">
            <button data-guide="assistir" className={primary} onClick={() => {
              dropRows(rows.current); opened = true
              nav(`/anime/${a.id}`, { state: { preview: a, hero: true, scroll: window.scrollY } })
            }}><Play size={17} className="fill-current" />Assistir</button>
            <button className={secondary} onClick={() => { launch(front.current?.querySelector('.hero-art')); nav(`/anime/${a.id}`, { state: { preview: a } }) }}><Info size={17} />Detalhes</button>
            <button className={secondary + ' px-3'} aria-pressed={saved} title={saved ? 'Tirar da minha lista' : 'Pôr na minha lista'} onClick={() => toggleList({ ref, title: a.title, cover: a.cover, banner: a.banner })}>
              <ListIcon on={saved} size={17} />
            </button>
          </div>
        </div>
        <span className="hero-band bg-white" /><span className="hero-band bg-accent-500" />
      </div>
      {n > 1 && (
        <div className="hero-thumbs">
          {shown.map((x, j) => (
            <button key={x.id} aria-label={`Destaque: ${x.title}`} aria-current={j === at} onClick={(e) => change(j, e.currentTarget.getBoundingClientRect())}>
              <Img src={x.banner} className="h-full w-full" />
              <span>{x.title}</span>
              {j === at && <i ref={bar} />}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
