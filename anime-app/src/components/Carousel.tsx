import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Pause, Play } from 'lucide-react'
import { useCuts } from '../recorte'
import { launch } from '../../../shared/flight'
import { animate, reduced, TIME } from '../../../shared/motion'
import { LAG, offsetOf, Reel } from '../../../shared/reel'
import { genrePt, type Anime } from '../lib/anilist'
import { LIST_KEY, toggleList, useStored, type Saved } from '../lib/store'
import { ListIcon, useClock, useOnScreen } from './motion'
import { btn, btnGhost, Img, Score } from './ui'

const SHOWN = 7
/** distância entre as capas, em larguras de capa */
const GAP = 0.62
const TILT = 34

/** Título com uma letra por elemento: cada uma segue o dedo um pouco depois da anterior. */
const Title = memo(function Title({ text }: { text: string }) {
  return (
    <span className="showcase-name line-clamp-2">
      {text.split(' ').map((w, k) => <span key={k}>{k > 0 && ' '}<span className="inline-block whitespace-nowrap">{Array.from(w).map((c, j) => <i key={j}>{c}</i>)}</span></span>)}
    </span>
  )
})

/**
 * A capa borrada do fundo, desenhada uma vez só e pequena: o filtro blur() do CSS era refeito a cada quadro, em tela
 * cheia. Esticada, ela continua lisa.
 */
const Backdrop = memo(function Backdrop({ src }: { src: string }) {
  const ref = useRef<HTMLCanvasElement>(null)
  useEffect(() => {
    const im = new Image()
    im.onload = () => {
      const c = ref.current?.getContext('2d')
      if (!c) return
      const { width: w, height: h } = c.canvas, s = Math.max(w / im.naturalWidth, h / im.naturalHeight)
      c.filter = 'blur(3px) saturate(1.25)'
      // um pouco maior que o quadro, para a borda não ficar transparente
      c.drawImage(im, (w - im.naturalWidth * s) / 2 - 6, (h - im.naturalHeight * s) / 2 - 6, im.naturalWidth * s + 12, im.naturalHeight * s + 12)
    }
    im.src = src
    return () => { im.onload = null }
  }, [src])
  return <canvas ref={ref} width={48} height={64} />
})

/** Só escreve o estilo que mudou desde o quadro anterior. */
const written = new WeakMap<Element, Record<string, string>>()
function put(el: HTMLElement, styles: Record<string, string>) {
  let was = written.get(el)
  if (!was) written.set(el, was = {})
  for (const k in styles) if (was[k] !== styles[k]) (el.style as unknown as Record<string, string>)[k] = was[k] = styles[k]
}
const parts = new WeakMap<Element, HTMLElement[]>()
/** As partes de um cartão ou as letras de um título, achadas uma vez só. */
function within(el: Element, find: () => Iterable<Element>) {
  let p = parts.get(el)
  if (!p?.[0]?.isConnected) parts.set(el, p = [...find()] as HTMLElement[])
  return p
}

/**
 * Destaques do Início. Usa a capa vertical, inteira quando está no meio: o banner da AniList é uma faixa de 1900×400 e,
 * numa tela em pé, só um pedaço aparecia. As capas seguem o dedo, soltam numa mola e trocam sozinhas a cada 7 segundos.
 */
export default function Carousel({ items }: { items: Anime[] }) {
  const nav = useNavigate()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [position, setPosition] = useState(0)   // sem limite: o resto da divisão diz qual é o cartão
  const [paused, setPaused] = useState(reduced)
  const [held, setHeld] = useState(false)
  /** cada toque recomeça a contagem dos 7 segundos */
  const [touches, setTouches] = useState(0)
  const root = useRef<HTMLDivElement>(null)
  const stage = useRef<HTMLDivElement>(null)
  const names = useRef<HTMLDivElement>(null)
  const backs = useRef<HTMLDivElement>(null)
  const fill = useRef<HTMLElement>(null)
  const swiped = useRef(false)
  /** o dedo está arrastando: o personagem volta para dentro da moldura */
  const [dragging, setDragging] = useState(false)
  const shown = items.filter((a) => a.cover).slice(0, SHOWN)
  const n = shown.length
  const cuts = useCuts(shown)

  const paint = useCallback((r: Reel) => {
    if (!stage.current || !n) return
    const p = r.position
    const at = (j: number, from = p) => offsetOf(j, from, n)
    const cards = stage.current.children as HTMLCollectionOf<HTMLElement>
    for (let j = 0; j < cards.length; j++) {
      const d = at(j), far = Math.abs(d), c = Math.max(-1, Math.min(1, d)), near = Math.abs(c)
      if (far >= 2) { put(cards[j], { visibility: 'hidden' }); continue }
      put(cards[j], {
        visibility: '',
        transform: `translateX(-50%) translateX(${(d * GAP * 100).toFixed(2)}%) rotateY(${(-c * TILT).toFixed(2)}deg) scale(${(1 - near * 0.16).toFixed(3)})`,
        opacity: Math.min(1, 2 - far).toFixed(3),
        zIndex: String(10 - Math.round(far * 4)),
        pointerEvents: far > 1.5 ? 'none' : '',
      })
      const [art, gloss, shade] = within(cards[j], () => cards[j].querySelector('.pop-frame')!.children)
      // a imagem anda menos que a moldura; no meio ela volta ao tamanho certo, sem corte
      put(art, { transform: `translateX(${(-c * 7).toFixed(2)}%) scale(${(1 + near * 0.15).toFixed(3)})` })
      put(gloss, { transform: `translateX(${(c * 170).toFixed(1)}%)`, opacity: (3.2 * near * (1 - near)).toFixed(3) })
      put(shade, { opacity: (near * 0.45).toFixed(3) })
    }
    if (backs.current) {
      backs.current.querySelectorAll('canvas').forEach((el, j) => {
        const d = at(j), far = Math.abs(d)
        put(el, far < 1 ? { visibility: '', opacity: (1 - far).toFixed(3), transform: `translateX(${(d * 9).toFixed(2)}%)` } : { visibility: 'hidden' })
      })
    }
    const titles = names.current?.children as HTMLCollectionOf<HTMLElement> | undefined
    for (let j = 0; titles && j < titles.length; j++) {
      const near = Math.min(Math.abs(at(j)), Math.abs(at(j, r.past(LAG))))
      put(titles[j], { visibility: near < 0.9 ? '' : 'hidden' })
      if (near >= 0.9) continue
      const letters = within(titles[j], () => titles[j].querySelectorAll('i'))
      const gap = Math.min(TIME.letter, LAG / Math.max(1, letters.length))
      letters.forEach((el, k) => {
        const d = at(j, r.past(k * gap))
        put(el, { transform: d ? `translateX(${(d * 110).toFixed(1)}px)` : '', opacity: Math.max(0, 1 - Math.abs(d) * 1.8).toFixed(3) })
      })
    }
  }, [n])

  const reel = useRef<Reel>()
  reel.current ??= new Reel((r) => draw.current(r))
  const draw = useRef(paint)
  draw.current = paint
  useLayoutEffect(() => { paint(reel.current!) }, [paint, shown[0]?.id]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => () => reel.current?.stop(), [])

  const moveTo = (p: number, velocity?: number) => {
    setPosition(p); setTouches((t) => t + 1)
    if (velocity === undefined) reel.current!.to(p, 0, reduced())
    if (reduced()) [stage.current, names.current].forEach((el) => el && animate(el, []))
  }
  const visible = useOnScreen(root, n)
  const running = n > 1 && !paused && !held && visible
  useClock(fill, { ms: TIME.reel, cycle: `${position}|${touches}|${paused}|${held}|${visible}|${n}`, running, onDone: () => moveTo(position + 1) })

  if (!n) {
    return (
      <div className="showcase safe-top">
        <div className="showcase-stage"><div className="showcase-card shimmer" /></div>
        <div className="h-[11.5rem]" />
      </div>
    )
  }

  const current = ((position % n) + n) % n
  const a = shown[current]
  const saved = mylist.some((x) => x.ref === 'anilist:' + a.id)
  const goTo = (j: number) => moveTo(position + offsetOf(j, position, n))
  const open = (from: Element | null) => { launch(from); nav(`/anime/${a.id}`, { state: { preview: a, top: true } }) }

  const down = (e: React.PointerEvent<HTMLDivElement>) => {
    swiped.current = false
    if (!e.isPrimary) return
    setHeld(true)
    if (n > 1) reel.current!.down(e.clientX, e.clientY, (stage.current?.querySelector<HTMLElement>('.showcase-card')?.offsetWidth ?? 220) * GAP)
  }
  const move = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.isPrimary && reel.current!.move(e.clientX, e.clientY, !reduced())) { swiped.current = true; setDragging(true); e.currentTarget.setPointerCapture(e.pointerId) }
  }
  const up = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!e.isPrimary) return
    setHeld(false); setDragging(false)
    const to = reel.current!.up(e.clientX, e.type !== 'pointerup', !reduced())
    if (to != null) moveTo(to, 0)
  }

  return (
    <div ref={root} className="showcase safe-top">
      <div ref={backs} className="showcase-backdrop" aria-hidden="true">
        {shown.map((x) => <Backdrop key={x.id} src={x.cover!} />)}
        {shown.map((x, j) => <span key={x.id} className="showcase-tint" data-on={j === current || undefined} style={{ background: x.color ?? 'rgb(var(--accent))' }} />)}
      </div>
      <div ref={stage} className="showcase-stage" data-guide="carrossel" onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}
        onClickCapture={(e) => { if (swiped.current) { e.preventDefault(); e.stopPropagation(); swiped.current = false } }}>
        {shown.map((x, j) => {
          const center = j === current, cut = cuts.get(x.cover!)
          return (
            <button key={x.id} type="button" className="showcase-card pop" data-cut={!!cut || undefined} data-pop={(cut && center && !dragging) || undefined} style={cut ? { '--top': cut.top } as React.CSSProperties : undefined} tabIndex={center ? 0 : -1} aria-hidden={!center}
              aria-label={center ? `Abrir ${x.title}` : undefined} onClick={(e) => (center ? open(e.currentTarget) : goTo(j))}>
              <span className="pop-shadow" />
              <span className="pop-frame">
                <span className="showcase-art"><Img src={x.cover} className="h-full w-full" /></span>
                <span className="showcase-gloss" />
                <span className="showcase-shade" />
              </span>
              {cut && <img className="pop-out" src={cut.src} alt="" />}
              {center && <span className="pop-down"><span className="absolute left-2 top-2"><Score value={x.score} /></span></span>}
            </button>
          )
        })}
      </div>
      <div className="relative px-4 text-center">
        <h1 className="sr-only">{a.title}</h1>
        <div ref={names} className="showcase-title" aria-hidden="true">{shown.map((x) => <div key={x.id}><Title text={x.title} /></div>)}</div>
        <p key={a.id} className="animate-fade truncate text-xs text-muted">{['Em alta', a.year, ...a.genres.slice(0, 2).map(genrePt)].filter(Boolean).join(' · ')}</p>
        <div className="mx-auto mt-3 flex max-w-md gap-2">
          <Link to={`/anime/${a.id}`} data-guide="assistir" className={btn + ' min-h-[2.75rem] flex-1'} onClick={(e) => { e.preventDefault(); open(stage.current!.children[current]) }}><Play size={17} className="fill-current" />Assistir</Link>
          <button aria-pressed={saved} className={btnGhost + ' min-h-[2.75rem]'} onClick={() => toggleList({ ref: 'anilist:' + a.id, title: a.title, cover: a.cover, banner: a.banner })}>
            <span className={'flex ' + (saved ? 'text-accent-400' : '')}><ListIcon on={saved} size={17} /></span>Minha lista
          </button>
        </div>
        {n > 1 && (
          <div className="showcase-dots">
            {shown.map((x, j) => (
              <button key={x.id} type="button" aria-label={x.title} aria-current={j === current} onClick={() => goTo(j)}>
                <span>{j === current && <i ref={fill} />}</span>
              </button>
            ))}
            <button type="button" className="showcase-pause" onClick={() => setPaused(!paused)} aria-label={paused ? 'Reproduzir destaques' : 'Pausar destaques'}>
              {paused ? <Play size={15} /> : <Pause size={15} />}
            </button>
          </div>
        )}
      </div>
    </div>
  )
}
