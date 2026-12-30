import { SPRING, springAt, type SpringName } from './motion'

/**
 * Carrossel que segue o dedo: guarda a posição (em cartões, com fração), solta numa mola a partir da velocidade do gesto
 * e avisa a cada quadro. Quem desenha é a tela, direto no elemento, sem passar pelo React.
 */

/** Distância de um cartão até o do meio, dando a volta na lista (o último fica à esquerda do primeiro). */
export function offsetOf(index: number, position: number, count: number) {
  const d = (((index - position) % count) + count) % count
  return d > count / 2 ? d - count : d
}

/** Gesto lento: vai ao cartão mais perto (com um empurrãozinho). Rápido: quanto mais veloz, mais longe, até {@code max}. */
export function landing(start: number, at: number, velocity: number, max = 3) {
  const fast = Math.abs(velocity) > 2
  let to = Math.round(fast ? at + velocity * 0.18 : at + Math.sign(at - start) * 0.12)
  if (fast && Math.sign(velocity) * (to - start) < 1) to = start + Math.sign(velocity)
  return Math.max(start - max, Math.min(start + max, to))
}

/** O rastro lembrado: o último pedaço do título chega este tanto depois do dedo, em ms. */
export const LAG = 180

export class Reel {
  position = 0
  /** o cartão de onde o gesto saiu, ou para onde a mola vai */
  target = 0
  private trail: { t: number; p: number }[] = []
  private raf = 0
  private until = 0
  private run: { t0: number; from: number; v: number } | null = null
  private touch: { x: number; y: number; step: number; from: number; moving: boolean; points: { t: number; x: number }[] } | null = null

  constructor(private paint: (r: Reel) => void, private name: SpringName = 'drag') {}

  get dragging() { return !!this.touch?.moving }

  /** Onde estava há {@code ms} milissegundos. */
  past(ms: number) {
    const at = performance.now() - ms
    for (let i = this.trail.length - 1; i >= 0; i--) if (this.trail[i].t <= at) return this.trail[i].p
    return this.trail[0]?.p ?? this.position
  }

  private set(p: number, now: number) {
    this.position = p
    this.trail.push({ t: now, p })
    while (this.trail.length > 2 && this.trail[1].t < now - LAG - 50) this.trail.shift()
    this.until = now + LAG + 50
  }

  private wake() { if (!this.raf) this.raf = requestAnimationFrame(this.frame) }

  private frame = () => {
    this.raf = 0
    const now = performance.now()
    if (this.run) {
      const t = (now - this.run.t0) / 1000
      const spec = SPRING[this.name]
      const left = springAt(spec, t, this.run.from - this.target, this.run.v)
      const rest = Math.abs(left) < 0.002 && Math.abs(springAt(spec, t + 0.03, this.run.from - this.target, this.run.v)) < 0.002
      if (rest || t > 3) this.run = null
      this.set(rest ? this.target : this.target + left, now)
    }
    this.paint(this)
    if (this.run || now < this.until) this.wake()
  }

  /** Vai até um cartão. {@code jump}: sem animar. */
  to(target: number, velocity = 0, jump = false) {
    this.target = target
    if (jump) { this.run = null; this.trail = []; this.position = target; this.paint(this); return }
    this.run = { t0: performance.now(), from: this.position, v: velocity }
    this.wake()
  }

  /** {@code step}: quantos pixels valem um cartão. */
  down(x: number, y: number, step: number) { this.touch = { x, y, step, from: this.target, moving: false, points: [{ t: performance.now(), x }] } }

  /** Devolve true no momento em que o toque vira arrasto. */
  move(x: number, y: number, follow = true): boolean {
    const t = this.touch
    if (!t) return false
    const dx = x - t.x
    let began = false
    if (!t.moving) {
      if (Math.abs(dx) < 8 || Math.abs(dx) < Math.abs(y - t.y)) return false
      // o cartão pode ser pego no meio do caminho: segue de onde está
      t.moving = began = true
      t.x = x + (this.position - t.from) * t.step
      this.run = null
    }
    const now = performance.now()
    t.points.push({ t: now, x })
    while (t.points.length > 2 && t.points[0].t < now - 90) t.points.shift()
    if (follow) { this.set(Math.max(t.from - 3.4, Math.min(t.from + 3.4, t.from - (x - t.x) / t.step)), now); this.wake() }
    return began
  }

  /** Solta. Devolve o cartão de destino, ou null se foi só um toque. */
  up(x: number, cancelled = false, follow = true): number | null {
    const t = this.touch
    this.touch = null
    if (!t?.moving) return null
    const now = performance.now()
    const first = t.points[0]
    const v = now - t.points[t.points.length - 1].t > 80 ? 0 : -(x - first.x) / t.step / (Math.max(8, now - first.t) / 1000)
    const at = follow ? this.position : t.from - (x - t.x) / t.step
    const to = cancelled ? t.from : landing(t.from, at, v)
    this.to(to, cancelled ? 0 : v, !follow)
    return to
  }

  stop() { cancelAnimationFrame(this.raf); this.raf = 0; this.run = null; this.touch = null }
}
