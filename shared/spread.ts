import { CURVE, reduced, TIME } from './motion'

type Transition = { ready: Promise<void>; finished: Promise<void> }

/**
 * A mudança de cor se espalha em círculo a partir do toque. {@code change} tem de repintar a tela antes de voltar.
 * WebViews sem View Transitions (antes da 111) trocam direto.
 */
export function spread(e: { clientX: number; clientY: number; currentTarget: EventTarget } | undefined, change: () => void) {
  const doc = document as Document & { startViewTransition?: (f: () => void) => Transition }
  if (!doc.startViewTransition || !e) { change(); return }
  // pelo teclado não há ponto: sai do meio do botão
  const b = (e.currentTarget as Element).getBoundingClientRect()
  const x = e.clientX || b.left + b.width / 2, y = e.clientY || b.top + b.height / 2
  const root = document.documentElement
  root.dataset.spread = ''
  const t = doc.startViewTransition(change)
  t.ready.then(() => {
    const far = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y))
    const frames = reduced() ? { opacity: [0, 1] } : { clipPath: [`circle(0px at ${x}px ${y}px)`, `circle(${far}px at ${x}px ${y}px)`] }
    root.animate(frames, { duration: reduced() ? TIME.still : TIME.theme, easing: CURVE, pseudoElement: '::view-transition-new(root)' })
  }).catch(() => undefined)
  t.finished.catch(() => undefined).then(() => { delete root.dataset.spread })
}
