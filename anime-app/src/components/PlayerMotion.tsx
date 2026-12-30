import { useCallback, useEffect, useRef, useState, type PointerEvent, type RefObject } from 'react'
import { animate, done, reduced, TIME } from '../../../shared/motion'

/** Movimento do player do computador. No celular e na TV, quem desenha isto é o player nativo (android-anime/.../PlayerActivity.kt). */

/** A arte do título com a claquete batendo, só enquanto o vídeo não começa. {@code onClap}: a claquete já bateu. */
export function Opening({ art, ready, onClap }: { art?: string; ready: boolean; onClap: () => void }) {
  const box = useRef<HTMLDivElement>(null), slate = useRef<HTMLDivElement>(null), arm = useRef<HTMLSpanElement>(null)
  const [gone, setGone] = useState(false)
  const clap = useRef(onClap)
  clap.current = onClap
  useEffect(() => {
    if (reduced()) { clap.current(); return }
    const hit = arm.current!.animate([{ transform: 'rotate(-26deg)', easing: 'ease-out' }, { transform: 'rotate(-30deg)', offset: 0.45, easing: 'cubic-bezier(.6,0,1,.6)' }, { transform: 'rotate(0deg)', offset: 0.72 }, { transform: 'rotate(-4deg)', offset: 0.84 }, { transform: 'rotate(0deg)' }], { duration: TIME.enter, fill: 'both' })
    let alive = true
    done(hit).then(() => { if (alive) { clap.current(); slate.current?.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.tap, fill: 'forwards' }) } })
    return () => { alive = false; hit.cancel() }
  }, [])
  // o vídeo começou: sai na hora, mesmo que a claquete não tenha batido
  useEffect(() => {
    if (!ready || !box.current) return
    clap.current()
    let alive = true
    done(box.current.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.screen, fill: 'forwards' })).then(() => { if (alive) setGone(true) })
    return () => { alive = false }
  }, [ready])
  if (gone) return null
  return (
    <div ref={box} aria-hidden="true" className="pointer-events-none absolute inset-0 overflow-hidden bg-black">
      {art && <img src={art} alt="" className="h-full w-full object-cover opacity-50" />}
      {!reduced() && (
        <div ref={slate} className="absolute left-1/2 top-1/2 -ml-12 -mt-10 w-24">
          <span ref={arm} className="slate mb-0.5 block h-4 origin-bottom-left rounded-sm" />
          <span className="slate block h-3" />
          <span className="block h-12 rounded-b-md bg-neutral-900 ring-1 ring-inset ring-white/25" />
        </div>
      )}
    </div>
  )
}

/** Os saltos de 10 s: a onda no lado do salto e a soma dos segundos enquanto os toques se repetem. */
export function useHops(jump: (seconds: number) => void) {
  const [hop, setHop] = useState<{ side: 1 | -1; total: number; id: number } | null>(null)
  const timer = useRef<number>()
  useEffect(() => () => clearTimeout(timer.current), [])
  const leap = useCallback((side: 1 | -1) => {
    jump(side * 10)
    setHop((h) => ({ side, total: h?.side === side ? h.total + 10 : 10, id: (h?.id ?? 0) + 1 }))
    clearTimeout(timer.current)
    timer.current = window.setTimeout(() => setHop(null), 800)
  }, [jump])
  return [leap, hop && <Hop key={hop.id} side={hop.side} total={hop.total} />] as const
}

function Hop({ side, total }: { side: 1 | -1; total: number }) {
  const wave = useRef<HTMLSpanElement>(null)
  useEffect(() => { animate(wave.current!, [{ transform: 'scale(.35)', opacity: 0.35 }, { transform: 'scale(1)', opacity: 0 }], { duration: TIME.ripple, keep: true, out: true }) }, [])
  return (
    <div className={'pointer-events-none absolute inset-y-0 w-1/3 overflow-hidden ' + (side > 0 ? 'right-0' : 'left-0')}>
      <span ref={wave} className="absolute left-1/2 top-1/2 -ml-[30vh] -mt-[30vh] h-[60vh] w-[60vh] rounded-full bg-white opacity-0" />
      <p role="status" className="absolute inset-x-0 top-1/2 -mt-4 text-center text-2xl font-bold tabular-nums" style={{ textShadow: '0 2px 6px #000' }}>{side > 0 ? '+' : '−'}{total} s</p>
    </div>
  )
}

/** O balão com o tempo: segue o mouse na barra com 60 ms de atraso e se inclina no caminho. */
export function useBubble(track: RefObject<HTMLElement>, label: (ratio: number) => string) {
  const el = useRef<HTMLSpanElement>(null)
  const move = useRef({ to: 0, at: 0, last: 0, frame: 0, on: false })
  const text = useRef(label)
  text.current = label
  const step = useCallback((now: number) => {
    const m = move.current, b = el.current
    if (!b) return
    const dt = Math.min(50, now - m.last || 16)
    m.last = now
    m.at = reduced() ? m.to : m.at + (m.to - m.at) * (1 - Math.exp(-dt / TIME.tilt))
    const left = m.to - m.at
    b.style.transform = `translateX(${m.at}px) translateX(-50%) rotate(${Math.max(-14, Math.min(14, left * 0.3))}deg)`
    m.frame = Math.abs(left) > 0.3 ? requestAnimationFrame(step) : 0
  }, [])
  useEffect(() => () => cancelAnimationFrame(move.current.frame), [])
  const onPointerMove = (e: PointerEvent) => {
    const r = track.current?.getBoundingClientRect(), m = move.current, b = el.current
    if (!r?.width || !b) return
    // o botão da barra tem 14 px e não passa das pontas
    const ratio = Math.max(0, Math.min(1, (e.clientX - r.left - 7) / Math.max(1, r.width - 14)))
    m.to = 7 + ratio * (r.width - 14)
    if (!m.on) { m.on = true; m.at = m.to }
    b.textContent = text.current(ratio)
    b.style.opacity = '1'
    if (!m.frame) { m.last = performance.now(); m.frame = requestAnimationFrame(step) }
  }
  const onPointerLeave = () => { move.current.on = false; if (el.current) el.current.style.opacity = '0' }
  const node = <span ref={el} aria-hidden="true" className="pointer-events-none absolute bottom-6 left-0 origin-bottom rounded-md bg-black/85 px-2 py-1 text-xs font-bold tabular-nums opacity-0 transition-opacity duration-100" />
  return [{ onPointerMove, onPointerLeave }, node] as const
}

/** "Pular abertura": enche em 5 s e some; volta junto com os controles. */
export function SkipPill({ label, paused, controls, onClick }: { label: string; paused: boolean; controls: boolean; onClick: () => void }) {
  const fill = useRef<HTMLSpanElement>(null)
  const run = useRef<Animation>()
  const [full, setFull] = useState(false)
  useEffect(() => {
    const a = run.current = fill.current!.animate([{ transform: 'scaleX(0)' }, { transform: 'scaleX(1)' }], { duration: TIME.skip, fill: 'both' })
    a.onfinish = () => setFull(true)
    return () => { a.onfinish = null; a.cancel() }
  }, [])
  useEffect(() => { const a = run.current; if (a && a.playState !== 'finished') { if (paused) a.pause(); else a.play() } }, [paused])
  const hidden = full && !controls
  return (
    <button onClick={(e) => { e.currentTarget.blur(); onClick() }} tabIndex={hidden ? -1 : 0} aria-hidden={hidden}
      className={'absolute bottom-28 right-6 overflow-hidden rounded-lg bg-white/70 px-4 py-2.5 text-sm font-bold text-black shadow-xl transition-opacity duration-200 ' + (hidden ? 'pointer-events-none opacity-0' : '')}>
      <span ref={fill} aria-hidden="true" className="absolute inset-0 origin-left bg-white" /><span className="relative">{label} ›</span>
    </button>
  )
}
