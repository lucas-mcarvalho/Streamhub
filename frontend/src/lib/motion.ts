import { animate as play } from 'framer-motion'

/** O movimento do site: os mesmos tempos, curva e molas de shared/motion.ts, no formato do framer-motion. */
export const TIME = { still: 0.12, screen: 0.24, fly: 0.36, arc: 0.42 } as const
export const CURVE: [number, number, number, number] = [0.2, 0.78, 0.18, 1]

/** Amortecimento e rigidez, como em spring() do Compose (massa 1). */
const spring = (damping: number, stiffness: number) => ({ type: 'spring' as const, stiffness, damping: 2 * damping * Math.sqrt(stiffness), mass: 1 })
export const SPRING = {
  /** pôsteres que deslizam para o lugar novo */
  sort: spring(0.8, 300),
}

export const reduced = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches

const visible = (selector: string) => Array.from(document.querySelectorAll<HTMLElement>(selector)).find((e) => e.offsetParent !== null)

/** Uma cópia da linha concluída encolhe até "Minha biblioteca"; a linha continua na lista, com os botões dela. */
export function flyToLibrary(row: HTMLElement) {
  const target = visible('[data-library-target]')
  if (!target || reduced()) return
  const a = row.getBoundingClientRect(), b = target.getBoundingClientRect()
  if (a.bottom < 0 || a.top > innerHeight) return
  const ghost = row.cloneNode(true) as HTMLElement
  ghost.setAttribute('aria-hidden', 'true')
  ghost.inert = true
  Object.assign(ghost.style, { position: 'fixed', left: a.left + 'px', top: a.top + 'px', width: a.width + 'px', height: a.height + 'px', margin: '0', zIndex: '70', pointerEvents: 'none', transform: 'none' })
  document.body.append(ghost)
  const dx = b.left + b.width / 2 - (a.left + a.width / 2), dy = b.top + b.height / 2 - (a.top + a.height / 2)
  const fly = ghost.animate([{ transform: 'none', opacity: 1 }, { opacity: 1, offset: 0.7 }, { transform: `translate(${dx}px,${dy}px) scale(${b.width / a.width})`, opacity: 0 }], { duration: TIME.fly * 1000, easing: `cubic-bezier(${CURVE.join()})`, fill: 'forwards' })
  const land = () => { ghost.remove(); play(target, { scale: [1, 1.12, 1] }, { duration: TIME.screen, ease: CURVE }) }
  fly.onfinish = land
  fly.oncancel = () => ghost.remove()
}
