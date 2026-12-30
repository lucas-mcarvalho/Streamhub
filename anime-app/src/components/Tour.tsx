import { useCallback, useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'
import { animate } from '../../../shared/motion'
import { isDesktop } from '../lib/native'
import { Personagem } from './Personagem'
import { backStack, btn, btnGhost } from './ui'

export type Step = { target: string; title: string; text: string }

const PAD = 6, GAP = 14, EDGE = 12
type Hole = { x: number; y: number; w: number; h: number; r: number }

/** Um retângulo de cantos redondos, sempre com o mesmo número de pontos, para um virar o outro. */
function outline({ x, y, w, h, r }: Hole) {
  const q = Math.max(0, Math.min(r, w / 2, h / 2))
  const corner = (cx: number, cy: number, from: number) => Array.from({ length: 6 }, (_, i) => {
    const a = ((from + i * 18) * Math.PI) / 180
    return `${(cx + q * Math.cos(a)).toFixed(1)}px ${(cy + q * Math.sin(a)).toFixed(1)}px`
  })
  const p = [...corner(x + q, y + q, 180), ...corner(x + w - q, y + q, 270), ...corner(x + w - q, y + h - q, 0), ...corner(x + q, y + h - q, 90)]
  return [...p, p[0]].join(',')
}
/** A tela inteira menos o ponto explicado. */
const cut = (h: Hole) => {
  const W = window.innerWidth, H = window.innerHeight
  return `polygon(evenodd,0px 0px,${W}px 0px,${W}px ${H}px,0px ${H}px,0px 0px,${outline(h)})`
}
/** Só o contorno em volta dele. */
const edge = ({ x, y, w, h, r }: Hole) => `polygon(evenodd,${outline({ x: x - 2, y: y - 2, w: w + 4, h: h + 4, r: r + 2 })},${outline({ x, y, w, h, r })})`

const find = (target: string) => Array.from(document.querySelectorAll<HTMLElement>(`[data-guide="${target}"]`)).find((e) => e.offsetWidth > 0)

function holeOf(el: Element): Hole {
  const b = el.getBoundingClientRect()
  const x = Math.max(4, b.left - PAD), y = Math.max(4, b.top - PAD)
  return { x, y, w: Math.min(window.innerWidth - 4, b.right + PAD) - x, h: Math.min(window.innerHeight - 4, b.bottom + PAD) - y, r: 16 }
}

/** Ao lado da luz, no primeiro lugar em que o balão cabe inteiro; sem espaço, embaixo da tela. */
function place(h: Hole, w: number, ht: number) {
  const W = window.innerWidth, H = window.innerHeight
  const x = Math.max(EDGE, Math.min(W - w - EDGE, h.x + h.w / 2 - w / 2))
  const y = Math.max(EDGE, Math.min(H - ht - EDGE, h.y + h.h / 2 - ht / 2))
  if (h.y + h.h + GAP + ht + EDGE <= H) return { x, y: h.y + h.h + GAP }
  if (h.y - GAP - ht >= EDGE) return { x, y: h.y - GAP - ht }
  if (h.x + h.w + GAP + w + EDGE <= W) return { x: h.x + h.w + GAP, y }
  if (h.x - GAP - w >= EDGE) return { x: h.x - GAP - w, y }
  return { x, y: H - ht - EDGE }
}

/**
 * Guia em cima da tela real: escurece tudo, menos o que está sendo explicado. A luz e o balão deslizam de um ponto ao
 * outro. O que não existir na tela é pulado. {@code single}: um ponto só, aberto pelo "Mostrar no app".
 */
export default function Tour({ steps, start = 0, single = false, onStep, onEnd }: { steps: Step[]; start?: number; single?: boolean; onStep?: (i: number) => void; onEnd: () => void }) {
  const [at, setAt] = useState(Math.min(start, steps.length - 1))
  const [missing, setMissing] = useState<number[]>([])
  const [ready, setReady] = useState(false)
  const way = useRef(1)
  const shade = useRef<HTMLDivElement>(null)
  const line = useRef<HTMLDivElement>(null)
  const bubble = useRef<HTMLDivElement>(null)
  const main = useRef<HTMLButtonElement>(null)
  const hole = useRef<Hole>()
  const target = useRef<HTMLElement>()
  const end = useRef(onEnd)
  end.current = onEnd

  const left = steps.map((_, i) => i).filter((i) => !missing.includes(i))
  const pos = left.indexOf(at)

  /** Põe a luz e o balão no alvo; {@code slide}: deslizando de onde estavam. */
  const put = useCallback((slide: boolean) => {
    const el = target.current, s = shade.current, l = line.current, b = bubble.current
    if (!el || !s || !l || !b) return
    const h = holeOf(el), old = hole.current
    if (old && !slide && Math.abs(h.x - old.x) + Math.abs(h.y - old.y) + Math.abs(h.w - old.w) + Math.abs(h.h - old.h) < 1.5) return
    const from = slide && old ? [getComputedStyle(s).clipPath, getComputedStyle(l).clipPath] : null
    const before = b.getBoundingClientRect()
    hole.current = h
    for (const x of [s, l, b]) x.getAnimations().forEach((a) => a.cancel())
    s.style.clipPath = cut(h); l.style.clipPath = edge(h); l.style.visibility = 'visible'
    const p = place(h, b.offsetWidth, b.offsetHeight)
    b.style.left = p.x + 'px'; b.style.top = p.y + 'px'; b.style.visibility = 'visible'
    if (from) {
      animate(s, [{ clipPath: from[0] }, { clipPath: cut(h) }], { spring: 'light' })
      animate(l, [{ clipPath: from[1] }, { clipPath: edge(h) }], { spring: 'light' })
      animate(b, [{ transform: `translate(${before.left - p.x}px,${before.top - p.y}px)` }, { transform: 'translate(0px,0px)' }], { spring: 'light' })
    } else if (!old) animate(b, [{ opacity: 0, transform: 'translateY(16px)' }, { opacity: 1, transform: 'none' }])
  }, [])

  const go = useCallback((dir: number) => {
    way.current = dir
    const next = left[pos + dir]
    if (next !== undefined) setAt(next)
    else if (dir > 0) end.current()
  }, [left.join(), pos]) // eslint-disable-line react-hooks/exhaustive-deps

  // acha o ponto do passo; os que dependem da internet têm alguns segundos para aparecer
  useEffect(() => {
    onStep?.(at)
    let tries = 0, timer = 0
    const look = () => {
      const el = find(steps[at].target)
      if (el) {
        const r = el.getBoundingClientRect()
        if (r.top < 0 || r.bottom > window.innerHeight) el.scrollIntoView({ block: 'center' })
        target.current = el
        setReady(true)
        put(true)
        return
      }
      if (++tries < (hole.current ? 8 : 45)) { timer = window.setTimeout(look, 100); return }
      const rest = left.filter((i) => i !== at)
      setMissing((m) => [...m, at])
      const next = way.current > 0 ? rest.find((i) => i > at) : [...rest].reverse().find((i) => i < at) ?? rest.find((i) => i > at)
      if (next === undefined) end.current(); else setAt(next)
    }
    look()
    return () => clearTimeout(timer)
  }, [at, steps]) // eslint-disable-line react-hooks/exhaustive-deps

  // a tela por baixo pode mudar de tamanho ou de lugar (girar, um aviso que aparece)
  useEffect(() => {
    const again = () => { if (target.current?.isConnected) put(false); else if (hole.current) { const el = find(steps[at].target); if (el) { target.current = el; put(false) } } }
    const id = setInterval(again, 250)
    window.addEventListener('resize', again)
    return () => { clearInterval(id); window.removeEventListener('resize', again) }
  }, [at, put, steps])

  useLayoutEffect(() => {
    const prev = document.body.style.overflow, focused = document.activeElement as HTMLElement | null
    document.body.style.overflow = 'hidden'
    return () => { document.body.style.overflow = prev; if (focused?.isConnected) focused.focus({ preventScroll: true }) }
  }, [])
  useEffect(() => { if (ready) main.current?.focus({ preventScroll: true }) }, [ready, at])

  // voltar do Android: um passo; no primeiro, o app fecha e o guia continua na próxima abertura
  const back = useRef<() => boolean>(() => false)
  back.current = () => { if (single) { end.current(); return true } if (pos > 0) { go(-1); return true } return false }
  useEffect(() => {
    const f = () => back.current()
    backStack.push(f)
    return () => { const i = backStack.lastIndexOf(f); if (i >= 0) backStack.splice(i, 1) }
  }, [])

  // teclado: nada chega ao app por baixo
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      e.stopImmediatePropagation()
      if (e.key === 'Escape') { e.preventDefault(); end.current(); return }
      if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') { e.preventDefault(); if (!e.altKey || e.key === 'ArrowLeft') { if (!single) go(e.key === 'ArrowRight' ? 1 : -1) } return }
      if (e.key === 'Tab') {
        e.preventDefault()
        const all = Array.from(bubble.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)') ?? [])
        const i = all.indexOf(document.activeElement as HTMLButtonElement)
        all[(i + (e.shiftKey ? -1 : 1) + all.length) % all.length]?.focus()
      } else if (e.key !== 'Enter' && e.key !== ' ') e.preventDefault()
    }
    window.addEventListener('keydown', key, true)
    return () => window.removeEventListener('keydown', key, true)
  }, [go, single])

  const s = steps[at]
  const last = pos === left.length - 1
  return (
    <div className="tour">
      <div ref={shade} className="tour-shade animate-fade" />
      <div ref={line} className="tour-line" style={{ visibility: 'hidden' }} />
      <div ref={bubble} role="dialog" aria-modal="true" aria-labelledby="tour-title" aria-describedby="tour-text" className="free tour-bubble" style={{ visibility: 'hidden' }}>
        <div className="flex gap-3">
          <Personagem className="w-12 shrink-0 self-start" />
          <div className="min-w-0 flex-1" aria-live="polite" aria-atomic="true">
            {!single && <span className="sr-only">Passo {pos + 1} de {left.length}.</span>}
            <p id="tour-title" className="font-bold leading-tight">{s.title}</p>
            <p id="tour-text" className="mt-1 text-[13px] leading-snug text-fg/80">{s.text}</p>
          </div>
        </div>
        {single ? <button ref={main} className={btn + ' mt-3 w-full py-2'} onClick={onEnd}>Entendi</button> : (
          <div className="mt-3 flex items-center gap-2">
            <button className="press -ml-1 px-1 py-2 text-xs font-semibold text-muted" onClick={onEnd}>Pular</button>
            <span className="flex min-w-0 flex-1 justify-center gap-1" aria-hidden="true">
              {left.map((i) => <span key={i} className="tour-dot" data-on={i <= at || undefined} style={{ '--w': i === at ? 1 : 0.4 } as CSSProperties} />)}
            </span>
            <button className={btnGhost + ' px-3 py-2 text-xs'} disabled={pos <= 0} onClick={() => go(-1)}>Voltar</button>
            <button ref={main} className={btn + ' px-3.5 py-2 text-xs'} onClick={() => go(1)}>{last ? 'Concluir' : 'Próximo'}</button>
          </div>
        )}
        {isDesktop && !single && <p className="mt-2 text-center text-[11px] text-muted">← → passam os passos · Esc pula</p>}
      </div>
    </div>
  )
}
