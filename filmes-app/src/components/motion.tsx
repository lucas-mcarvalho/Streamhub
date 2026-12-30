import { isOpened, opened } from '../../../shared/opening'
import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type MouseEvent, type ReactNode, type RefObject } from 'react'
import { flushSync } from 'react-dom'
import { ArrowLeft, Check, Plus } from 'lucide-react'
import { animate, countUp, reduced, ringFrames, springTo, TIME } from '../../../shared/motion'
import { land, leaveFlight } from '../../../shared/flight'
import { spread } from '../../../shared/spread'
import { isDesktop } from '../lib/native'
import { getSettings, useSettings, type Settings } from '../lib/store'
import { applyTheme } from '../lib/theme'

/** Peças animadas iguais nos apps Animes e Filmes e Séries (este arquivo é o mesmo nos dois). */

/** Falso quando o elemento saiu da tela, a janela foi escondida ou o app foi para segundo plano. */
export function useOnScreen(ref: RefObject<Element>, ready: unknown = true) {
  const [seen, setSeen] = useState(true)
  const [awake, setAwake] = useState(() => !document.hidden)
  useEffect(() => {
    const on = () => setAwake(!document.hidden)
    document.addEventListener('visibilitychange', on)
    return () => document.removeEventListener('visibilitychange', on)
  }, [])
  useEffect(() => {
    if (!ref.current) return
    const io = new IntersectionObserver((e) => setSeen(e[e.length - 1].isIntersecting), { threshold: 0.15 })
    io.observe(ref.current)
    return () => io.disconnect()
  }, [ref, !!ready]) // eslint-disable-line react-hooks/exhaustive-deps
  return seen && awake
}

/**
 * A barra que enche até a próxima troca é o próprio relógio: quando ela termina, chama {@code onDone}. Pausar guarda o
 * ponto; mudar {@code cycle} recomeça.
 */
export function useClock(bar: RefObject<HTMLElement>, o: { ms: number; cycle: unknown; running: boolean; onDone: () => void }) {
  const cb = useRef(o.onDone)
  cb.current = o.onDone
  const anim = useRef<Animation>()
  useEffect(() => {
    if (!bar.current) return
    const frames = reduced() ? [{ opacity: 1 }, { opacity: 1 }] : [{ transform: 'scaleX(0)' }, { transform: 'scaleX(1)' }]
    const a = bar.current.animate(frames, { duration: o.ms, fill: 'both' })
    a.onfinish = () => cb.current()
    if (!o.running) a.pause()
    anim.current = a
    return () => { a.onfinish = null; a.cancel() }
  }, [o.cycle, o.ms]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { if (o.running) anim.current?.play(); else anim.current?.pause() }, [o.running])
}

/** Título em letras soltas, para subirem uma a uma por trás da máscara. Leitores de tela leem o texto inteiro. */
export function Letters({ text, className = '' }: { text: string; className?: string }) {
  let i = 0
  return (
    <>
      <span className="sr-only">{text}</span>
      <span aria-hidden="true" className={'letters ' + className}>
        {text.split(' ').map((w, k) => <span key={k}>{k > 0 && ' '}<span className="word">{Array.from(w).map((c, j) => <span key={j} className="letter" style={{ '--i': Math.min(i++, 26) } as CSSProperties}>{c}</span>)}</span></span>)}
      </span>
    </>
  )
}

/** Anel que se fecha até {@code value} (0 a 1). {@code draw}: desenha ao aparecer; senão já começa pronto. */
export function Ring({ value, draw = true, ms = TIME.count, size = 40, className = '', children }: { value: number; draw?: boolean; ms?: number; size?: number; className?: string; children?: ReactNode }) {
  const fill = useRef<HTMLSpanElement>(null)
  const drawn = useRef(false)
  useLayoutEffect(() => {
    const el = fill.current
    if (!el) return
    const frames = ringFrames(value)
    el.style.clipPath = value >= 1 ? '' : String(frames[frames.length - 1].clipPath)
    el.style.visibility = value > 0 ? '' : 'hidden'
    if (!draw || value <= 0 || drawn.current) return
    drawn.current = true
    const a = animate(el, frames, { duration: ms, easing: 'ease-out' })
    return () => { a.cancel(); drawn.current = false }
  }, [value, draw, ms])
  return <span className={'ring-track ' + className} style={{ width: size, height: size }}><span ref={fill} className="ring-fill" />{children}</span>
}

/** Nota com o anel que se desenha e o número que conta. {@code max}: a maior nota possível. */
export function Rating({ value, max = 10, size = 42 }: { value: number; max?: number; size?: number }) {
  const text = useRef<HTMLSpanElement>(null)
  const format = (v: number) => v.toFixed(1).replace('.', ',')
  useEffect(() => (text.current ? countUp(text.current, value, format) : undefined), [value])
  return (
    <span role="img" aria-label={`Nota ${format(value)} de ${max}`} className="text-amber-500">
      <Ring value={value / max} size={size}><span ref={text} aria-hidden="true" className="text-[12px] font-extrabold tabular-nums text-fg">{format(value)}</span></Ring>
    </span>
  )
}

/** O + que vira check quando o título entra na Minha lista. */
export function ListIcon({ on, size = 18 }: { on: boolean; size?: number }) {
  return <span className="swap-icon" aria-hidden="true"><Plus size={size} data-off={on || undefined} /><Check size={size} data-off={!on || undefined} /></span>
}

/** Feixe da aba ativa: a borda da frente corre até o destino e a de trás vem atrás, esticando o feixe no caminho. */
export function TabBeam({ index, count }: { index: number; count: number }) {
  const el = useRef<HTMLSpanElement>(null)
  const edge = useRef<{ a: number; b: number } | null>(null)
  useLayoutEffect(() => {
    const s = el.current?.style
    if (!s) return
    s.opacity = index < 0 ? '0' : '1'
    if (index < 0) { edge.current = null; return }
    const W = 0.46, off = (1 - W) / 2
    const draw = () => { const e = edge.current!; s.transform = `translateX(${(((e.a + off) / W) * 100).toFixed(2)}%) scaleX(${((e.b - e.a + W) / W).toFixed(4)})` }
    // a e b: em que aba estão a borda esquerda e a direita
    if (!edge.current) { edge.current = { a: index, b: index }; draw(); return }
    const e = edge.current, right = index > e.a
    const stops = [
      springTo(right ? 'beamBack' : 'beamFront', e.a, index, 0, (v) => { e.a = v; draw() }),
      springTo(right ? 'beamFront' : 'beamBack', e.b, index, 0, (v) => { e.b = v; draw() }),
    ]
    return () => stops.forEach((stop) => stop())
  }, [index, count])
  return <span ref={el} aria-hidden="true" className="tab-beam" style={{ width: `${46 / count}%` }} />
}

/**
 * Topo da página do título: enquanto ela rola, a imagem fica para trás, a capa encolhe e uma barra fina aparece com o nome.
 * {@code head}: o bloco com a imagem (dentro de [data-art], que a recorta) e a capa ([data-flight-target]).
 */
export function ShrinkTop({ head, title, cover, onBack, children }: { head: RefObject<HTMLElement>; title: string; cover?: string; onBack?: () => void; children?: ReactNode }) {
  const bar = useRef<HTMLDivElement>(null)
  useEffect(() => {
    let id = 0
    const still = reduced()
    const paint = () => {
      id = 0
      const h = head.current, b = bar.current
      if (!h || !b) return
      const H = h.offsetHeight || 1, y = window.scrollY
      const shown = Math.max(0, Math.min(1, (y - H * 0.62) / (H * 0.3)))
      b.style.visibility = shown > 0 ? 'visible' : 'hidden'
      b.style.opacity = String(still ? (shown > 0.5 ? 1 : 0) : shown)
      if (still) return
      b.style.transform = `translateY(${((shown - 1) * 14).toFixed(1)}px)`
      const p = Math.max(0, Math.min(1, y / H))
      const art = h.querySelector<HTMLElement>('[data-art]')?.firstElementChild as HTMLElement | null, card = h.querySelector<HTMLElement>('[data-flight-target]')
      if (art) art.style.transform = p ? `translateY(${(p * H * 0.28).toFixed(1)}px) scale(${(1 - p * 0.08).toFixed(3)})` : ''
      if (card) { card.style.transformOrigin = '0 100%'; card.style.transform = p ? `scale(${(1 - p * 0.45).toFixed(3)})` : '' }
    }
    const on = () => { if (!id) id = requestAnimationFrame(paint) }
    window.addEventListener('scroll', on, { passive: true })
    window.addEventListener('resize', on)
    paint()
    return () => { cancelAnimationFrame(id); window.removeEventListener('scroll', on); window.removeEventListener('resize', on) }
  }, [head])
  return (
    <div ref={bar} className={'shrink-bar ' + (isDesktop ? 'left-[220px] right-0 top-14' : 'inset-x-0 top-0')} style={{ visibility: 'hidden' }}>
      <div className="flex items-center gap-3 px-3 py-2">
        {onBack && <button aria-label="Voltar" onClick={onBack} className="press rounded-full p-2 text-fg"><ArrowLeft size={20} /></button>}
        {cover && <img src={cover} alt="" className="h-10 w-7 shrink-0 rounded object-cover" />}
        <p className="min-w-0 flex-1 truncate text-sm font-bold">{title}</p>
        {children}
      </div>
    </div>
  )
}

/**
 * Lista que se reordena deslizando. Enquanto o dedo está nela nada muda de lugar: o que chega entra no fim e a ordem certa
 * vem depois de soltar. {@code active}: a lista está na tela. Os itens precisam de data-k com a chave.
 */
export function useRank<T>(items: T[], keyOf: (x: T) => string, list: RefObject<HTMLElement>, active: boolean): T[] {
  const byKey = new Map(items.map((x) => [keyOf(x), x]))
  const wanted = [...byKey.keys()]
  const [order, setOrder] = useState(wanted)
  const [held, setHeld] = useState(false)
  const tops = useRef<Map<string, number>>()
  const known = new Set(order)
  const now = [...order.filter((k) => byKey.has(k)), ...wanted.filter((k) => !known.has(k))]
  const sorted = now.join('\n') === wanted.join('\n')

  useEffect(() => {
    const down = (e: TouchEvent) => { if (list.current?.contains(e.target as Node)) setHeld(true) }
    const up = (e: TouchEvent) => { if (!e.touches.length) setHeld(false) }
    window.addEventListener('touchstart', down, { passive: true })
    window.addEventListener('touchend', up)
    window.addEventListener('touchcancel', up)
    return () => { window.removeEventListener('touchstart', down); window.removeEventListener('touchend', up); window.removeEventListener('touchcancel', up) }
  }, [list])
  useEffect(() => {
    if (sorted || held || !active) return
    const id = setTimeout(() => {
      tops.current = new Map(Array.from(list.current?.querySelectorAll<HTMLElement>('[data-k]') ?? [], (e) => [e.dataset.k!, e.getBoundingClientRect().top]))
      setOrder(wanted)
    }, 260)
    return () => clearTimeout(id)
  }, [wanted.join('\n'), sorted, held, active]) // eslint-disable-line react-hooks/exhaustive-deps
  useLayoutEffect(() => {
    const old = tops.current
    tops.current = undefined
    if (!old || reduced()) return
    list.current?.querySelectorAll<HTMLElement>('[data-k]').forEach((e) => {
      const was = old.get(e.dataset.k!), top = e.getBoundingClientRect().top
      // o que está longe da tela não precisa deslizar
      if (was == null || Math.abs(was - top) < 1 || (was > innerHeight && top > innerHeight)) return
      animate(e, [{ transform: `translateY(${was - top}px)` }, { transform: 'translateY(0px)' }], { spring: 'rank' })
    })
  }, [order]) // eslint-disable-line react-hooks/exhaustive-deps
  return now.map((k) => byKey.get(k)!)
}

/** Velocidade medida contra a que o vídeo precisa ({@code ratio} 1 = o necessário, no meio da barra). */
export function SpeedBar({ ratio }: { ratio: number }) {
  return <span className="gauge" aria-hidden="true"><span className={ratio >= 1.5 ? 'bg-emerald-500' : ratio >= 1 ? 'bg-amber-500' : 'bg-red-500'} style={{ transform: `scaleX(${Math.max(0.02, Math.min(1, ratio / 2)).toFixed(3)})` }} /></span>
}

/** Troca de tema ou cor que se espalha a partir do toque. */
export function useRecolor() {
  const [, set] = useSettings()
  return (e: MouseEvent, v: Partial<Settings>) => spread(e, () => { flushSync(() => set(v)); applyTheme(getSettings()) })
}

/** Lugar do cabeçalho enquanto os dados do título não chegam: a capa que veio voando já pousa no lugar certo. */
export function TitleSkeleton({ art, pull, wide }: { art: string; pull: string; wide?: boolean }) {
  const cover = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => land(cover.current), [])
  return (
    <>
      <div className={'shimmer ' + art} />
      <div className={`relative flex ${pull} ${wide ? 'gap-7 px-8' : 'gap-4 px-4'}`}>
        <div ref={cover} data-flight-target className={`shimmer aspect-[2/3] shrink-0 self-start rounded-xl ${wide ? 'w-[180px]' : 'w-28'}`} />
        <div className="flex-1 space-y-2 self-end pb-1"><div className="shimmer h-5 w-3/4 rounded" /><div className="shimmer h-4 w-1/2 rounded" /></div>
      </div>
      <p role="status" className="sr-only">Carregando…</p>
    </>
  )
}

/** A capa que voa pousa em {@code cover} quando o cabeçalho aparece; ao sair da tela o voo é desfeito. */
export function useLanding(cover: RefObject<HTMLElement>, ready: unknown, top = false) {
  useLayoutEffect(() => { if (ready) land(cover.current, top) }, [ready]) // eslint-disable-line react-hooks/exhaustive-deps
  const here = useRef(false)
  useEffect(() => { here.current = true; return () => { here.current = false; leaveFlight(() => !here.current) } }, [])
}

/** A abertura do app já saiu da frente? Guia, novidades e avisos esperam por ela. */
export function useOpened() {
  const [is, set] = useState(isOpened)
  useEffect(() => { opened.then(() => set(true)) }, [])
  return is
}
