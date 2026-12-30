import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode, type RefObject } from 'react'
import { Check, Plus } from 'lucide-react'
import { animate, countUp, reduced, ringFrames, TIME } from '../../../shared/motion'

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
