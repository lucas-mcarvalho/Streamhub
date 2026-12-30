/**
 * O movimento dos apps Animes e Filmes e Séries (celular e computador): tempos, curva e molas ficam só aqui.
 * O CSS lê os mesmos valores pelas variáveis que {@link installMotion} põe na página (--t-fly, --spring-drag…).
 * Na TV os valores ficam em tv-hub/.../Motion.kt, no player em android-anime/.../Motion.kt e no site em frontend/src/lib/motion.ts.
 */

export const TIME = {
  tap: 120, still: 120, lost: 200, screen: 240, tilt: 60,
  /** a capa que voa, a janela que encolhe, o cartão que abre */
  fly: 360,
  ripple: 300, ring: 400, tint: 450, theme: 480, beam: 500,
  /** entrar no filme e o corte diagonal */
  enter: 520, count: 600,
  stagger: 40, letter: 14,
  reel: 7000, hero: 8000, news: 4000, skip: 5000,
  /** a capa espera os dados do título até aqui; depois vira um fade */
  patience: 1500,
} as const

export const CURVE = 'cubic-bezier(.2,.78,.18,1)'

/** Amortecimento e rigidez, como em spring() do Compose (massa 1). */
export const SPRING = {
  drag: [0.8, 300], thumb: [0.85, 260], light: [0.85, 260], sheet: [0.85, 260], preview: [0.8, 260], rank: [0.8, 260],
  check: [0.45, 420], leap: [0.6, 320], turn: [0.85, 90], beamFront: [1, 700], beamBack: [1, 190],
} as const satisfies Record<string, readonly [number, number]>
export type SpringName = keyof typeof SPRING

/** Quanto falta para o destino em {@code t} segundos, saindo de {@code x0} com a velocidade {@code v0} (por segundo). */
export function springAt([damping, stiffness]: readonly [number, number], t: number, x0 = 1, v0 = 0) {
  const w = Math.sqrt(stiffness)
  if (damping >= 1) return Math.exp(-w * t) * (x0 + (v0 + w * x0) * t)
  const d = w * Math.sqrt(1 - damping * damping)
  return Math.exp(-damping * w * t) * (x0 * Math.cos(d * t) + ((v0 + damping * w * x0) / d) * Math.sin(d * t))
}

/** Duração até a mola ficar a menos de 0,2% do destino, em ms. */
export function springTime(spring: readonly [number, number]) {
  let last = 0
  for (let ms = 0; ms <= 3000; ms += 10) if (Math.abs(springAt(spring, ms / 1000)) > 0.002) last = ms
  return last + 10
}

/** A mola como linear() do CSS. */
export function springLinear(spring: readonly [number, number], points = 40) {
  const total = springTime(spring) / 1000
  const at = Array.from({ length: points + 1 }, (_, i) => (i === points ? 1 : +(1 - springAt(spring, (total * i) / points)).toFixed(4)))
  return `linear(${at.join(',')})`
}

/** Curva parecida para WebViews sem linear() (Chrome anterior ao 113); as molas soltas passam um pouco do destino. */
const springBezier = ([damping]: readonly [number, number]) => (damping < 0.7 ? 'cubic-bezier(.3,1.55,.5,1)' : damping < 0.9 ? 'cubic-bezier(.2,1.05,.3,1)' : CURVE)

const inBrowser = typeof document !== 'undefined'
const hasLinear = inBrowser && !!window.CSS?.supports?.('transition-timing-function', 'linear(0,.5,1)')

const cache = new Map<string, { duration: number; easing: string }>()
/** Duração e curva de uma mola, prontas para {@code element.animate}. */
export function spring(name: SpringName) {
  let v = cache.get(name)
  if (!v) cache.set(name, v = { duration: springTime(SPRING[name]), easing: hasLinear ? springLinear(SPRING[name]) : springBezier(SPRING[name]) })
  return v
}

const kebab = (s: string) => s.replace(/[A-Z]/g, (c) => '-' + c.toLowerCase())

/** Põe os tempos e as molas na página, para o CSS. Chamar antes de desenhar o app. */
export function installMotion() {
  const root = document.documentElement.style
  root.setProperty('--curve', CURVE)
  for (const [k, v] of Object.entries(TIME)) root.setProperty('--t-' + kebab(k), v + 'ms')
  for (const k of Object.keys(SPRING) as SpringName[]) {
    root.setProperty(`--spring-${kebab(k)}`, spring(k).easing)
    root.setProperty(`--spring-${kebab(k)}-t`, spring(k).duration + 'ms')
  }
}

export const reduced = () => inBrowser && !!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches

type Options = { duration?: number; easing?: string; delay?: number; spring?: SpringName; /** o elemento está saindo */ out?: boolean; keep?: boolean }

/**
 * {@code element.animate} com os valores daqui. Com movimento reduzido vira um fade curto, sem deslocar nada.
 * {@code keep}: o último quadro continua valendo depois do fim.
 */
export function animate(el: Element, frames: Keyframe[], o: Options = {}): Animation {
  const fill: FillMode = o.keep || o.out ? 'both' : 'backwards'
  if (reduced()) return el.animate([{ opacity: o.out ? 1 : 0 }, { opacity: o.out ? 0 : 1 }], { duration: TIME.still, easing: 'ease-out', fill })
  const s = o.spring ? spring(o.spring) : undefined
  return el.animate(frames, { duration: o.duration ?? s?.duration ?? TIME.fly, easing: o.easing ?? s?.easing ?? CURVE, delay: o.delay ?? 0, fill })
}

/** Fim da animação, mesmo que ela seja cancelada (ex.: o elemento saiu da tela). */
export const done = (a: Animation) => a.finished.then(() => undefined, () => undefined)

/** Leva um número de {@code from} a {@code to} com uma mola, partindo da velocidade do dedo. Devolve como parar. */
export function springTo(name: SpringName, from: number, to: number, velocity: number, onFrame: (v: number) => void, onEnd?: () => void) {
  if (reduced()) { onFrame(to); onEnd?.(); return () => {} }
  const spec = SPRING[name]
  const t0 = performance.now()
  let id = 0
  const step = (now: number) => {
    const t = Math.max(0, now - t0) / 1000
    const left = springAt(spec, t, from - to, velocity)
    const ahead = springAt(spec, t + 0.03, from - to, velocity)
    if ((Math.abs(left) < 0.002 && Math.abs(ahead) < 0.002) || t > 3) { onFrame(to); onEnd?.(); return }
    onFrame(to + left)
    id = requestAnimationFrame(step)
  }
  id = requestAnimationFrame(step)
  return () => cancelAnimationFrame(id)
}

export type Box = { left: number; top: number; width: number; height: number }

/**
 * Quadros para um elemento do tamanho de {@code to} parecer sair de {@code from}: escala igual nos dois eixos e o que
 * sobra é recortado, para a imagem não esticar.
 */
export function growFrames(from: Box, to: Box, roundFrom = 12, roundTo = 0): [Keyframe, Keyframe] {
  const s = Math.max(from.width / to.width, from.height / to.height) || 0.01
  const x = from.left + from.width / 2 - (to.left + to.width / 2)
  const y = from.top + from.height / 2 - (to.top + to.height / 2)
  const cx = Math.max(0, (to.width - from.width / s) / 2)
  const cy = Math.max(0, (to.height - from.height / s) / 2)
  return [
    { transform: `translate(${x}px,${y}px) scale(${s})`, clipPath: `inset(${cy}px ${cx}px round ${roundFrom / s}px)` },
    { transform: 'translate(0px,0px) scale(1)', clipPath: `inset(0px 0px round ${roundTo}px)` },
  ]
}

/** Recorte em leque para um anel se desenhar até {@code value} (0 a 1), só com clip-path. */
export function ringFrames(value: number, steps = 16): Keyframe[] {
  const end = Math.max(0, Math.min(1, value)) * 360
  const wedge = (deg: number) => 'polygon(50% 50%,' + Array.from({ length: 13 }, (_, i) => {
    const a = ((deg * i) / 12) * (Math.PI / 180)
    return `${(50 + 110 * Math.sin(a)).toFixed(2)}% ${(50 - 110 * Math.cos(a)).toFixed(2)}%`
  }).join(',') + ')'
  return Array.from({ length: steps + 1 }, (_, i) => ({ clipPath: wedge((end * i) / steps) }))
}

/** Conta de 0 até {@code to}, escrevendo direto no elemento. Devolve como parar. */
export function countUp(el: Element, to: number, format: (v: number) => string, ms: number = TIME.count) {
  if (reduced()) { el.textContent = format(to); return () => {} }
  const t0 = performance.now()
  let id = 0
  const step = (now: number) => {
    const t = Math.min(1, Math.max(0, now - t0) / ms)
    el.textContent = format(to * (1 - (1 - t) ** 3))
    if (t < 1) id = requestAnimationFrame(step)
  }
  step(t0)
  return () => { cancelAnimationFrame(id); el.textContent = format(to) }
}
