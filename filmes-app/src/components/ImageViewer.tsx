import { useEffect, useRef, useState, type PointerEvent } from 'react'
import { createPortal } from 'react-dom'
import { X } from 'lucide-react'
import { isDesktop } from '../lib/native'
import { backStack, Img } from './ui'

/** Imagem que, no celular, abre em tela cheia ao toque (este arquivo é o mesmo nos apps Animes e Filmes e Séries). */
export function ZoomImage({ src, label, onReady }: { src?: string; label: string; onReady?: () => void }) {
  const [open, setOpen] = useState(false)
  const img = <Img src={src} onReady={onReady} className="h-full w-full" />
  if (isDesktop || !src) return img
  return (
    <>
      <button type="button" aria-label={label} className="block h-full w-full" onClick={() => setOpen(true)}>{img}</button>
      {open && createPortal(<Viewer src={src} label={label} onClose={() => setOpen(false)} />, document.body)}
    </>
  )
}

/** A mesma imagem no maior tamanho que o site dela tem (TMDB e Metahub põem o tamanho no endereço). */
export const fullSize = (url: string) => url.replace(/(image\.tmdb\.org\/t\/p\/)[^/]+\//, '$1original/').replace(/(images\.metahub\.space\/\w+\/)(?:small|medium)\//, '$1large/')

const MAX = 5
type View = { s: number; x: number; y: number }

/** Pinça ou dois toques ampliam; arrastar move a ampliada e, no tamanho normal, fecha. Fecha também no X, fora da imagem ou no voltar. */
function Viewer({ src, label, onClose }: { src: string; label: string; onClose: () => void }) {
  const close = useRef(onClose)
  close.current = onClose
  const root = useRef<HTMLDivElement>(null)
  const pic = useRef<HTMLImageElement>(null)
  const view = useRef<View>({ s: 1, x: 0, y: 0 })
  const fingers = useRef(new Map<number, { x: number; y: number }>())
  const base = useRef({ s: 1, x: 0, y: 0, cx: 0, cy: 0, dist: 0 })
  const tap = useRef({ at: 0, x: 0, y: 0, moved: false, last: 0 })
  const [shown, setShown] = useState(src)   // a que já está na tela aparece na hora; a grande entra quando chega

  useEffect(() => {
    const prev = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const back = () => { close.current(); return true }
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') close.current() }
    backStack.push(back)
    window.addEventListener('keydown', key)
    const big = new Image()
    big.onload = () => setShown(big.src)
    if (fullSize(src) !== src) big.src = fullSize(src)
    return () => {
      document.body.style.overflow = prev
      window.removeEventListener('keydown', key)
      big.onload = null
      const i = backStack.lastIndexOf(back)
      if (i >= 0) backStack.splice(i, 1)
    }
  }, [src])

  const put = (v: View, smooth = false) => {
    view.current = v
    const el = pic.current, bg = root.current
    if (!el || !bg) return
    el.style.transition = smooth ? 'transform .22s ease-out' : 'none'
    el.style.transform = `translate(${v.x.toFixed(1)}px,${v.y.toFixed(1)}px) scale(${v.s.toFixed(3)})`
    bg.style.backgroundColor = `rgb(0 0 0 / ${v.s > 1 ? 0.96 : Math.max(0.35, 0.96 - Math.abs(v.y) / 500).toFixed(2)})`
  }
  /** Sem deixar sobrar vazio de um lado com imagem escondida do outro. */
  const inside = (v: View): View => {
    const el = pic.current!
    const mx = Math.max(0, (el.offsetWidth * v.s - innerWidth) / 2), my = Math.max(0, (el.offsetHeight * v.s - innerHeight) / 2)
    return { s: v.s, x: Math.max(-mx, Math.min(mx, v.x)), y: Math.max(-my, Math.min(my, v.y)) }
  }
  /** Amplia mantendo parado o ponto (cx, cy), contado do centro da tela. */
  const around = (from: View, s: number, cx: number, cy: number, tx = cx, ty = cy): View => ({ s, x: tx - ((cx - from.x) * s) / from.s, y: ty - ((cy - from.y) * s) / from.s })
  const center = () => {
    const p = [...fingers.current.values()]
    const x = p.reduce((n, a) => n + a.x, 0) / p.length - innerWidth / 2, y = p.reduce((n, a) => n + a.y, 0) / p.length - innerHeight / 2
    return { x, y, dist: p.length > 1 ? Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y) : 0 }
  }
  const begin = () => { const c = center(); base.current = { ...view.current, cx: c.x, cy: c.y, dist: c.dist } }

  const down = (e: PointerEvent) => {
    if ((e.target as Element).closest('button')) return
    root.current!.setPointerCapture(e.pointerId)
    fingers.current.set(e.pointerId, { x: e.clientX, y: e.clientY })
    if (fingers.current.size === 1) tap.current = { ...tap.current, at: e.timeStamp, x: e.clientX, y: e.clientY, moved: false }
    else tap.current.moved = true
    begin()
  }
  const move = (e: PointerEvent) => {
    if (!fingers.current.has(e.pointerId)) return
    fingers.current.set(e.pointerId, { x: e.clientX, y: e.clientY })
    if (Math.hypot(e.clientX - tap.current.x, e.clientY - tap.current.y) > 8) tap.current.moved = true
    if (!tap.current.moved) return
    const b = base.current, c = center()
    if (b.dist) put(around(b, Math.max(1, Math.min(MAX, (b.s * c.dist) / b.dist)), b.cx, b.cy, c.x, c.y))
    else if (b.s > 1) put(inside({ s: b.s, x: b.x + c.x - b.cx, y: b.y + c.y - b.cy }))
    else put({ s: 1, x: 0, y: c.y - b.cy })
  }
  const up = (e: PointerEvent) => {
    if (!fingers.current.delete(e.pointerId)) return
    if (fingers.current.size) { begin(); return }
    const t = tap.current, v = view.current
    if (e.type === 'pointerup' && !t.moved && e.timeStamp - t.at < 400) {
      const r = pic.current!.getBoundingClientRect()
      if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) { close.current(); return }
      const twice = e.timeStamp - t.last < 320
      t.last = twice ? 0 : e.timeStamp
      // faixa larga e fina (fundo dos animes): amplia mais, até ela ocupar boa parte da altura
      const near = Math.max(2.5, Math.min(MAX, (innerHeight * 0.6) / pic.current!.offsetHeight))
      if (twice) put(v.s > 1.05 ? { s: 1, x: 0, y: 0 } : inside(around(v, near, e.clientX - innerWidth / 2, e.clientY - innerHeight / 2)), true)
      return
    }
    if (e.type === 'pointerup' && v.s <= 1 && !base.current.dist && Math.abs(v.y) > 110) { close.current(); return }
    put(v.s > 1.05 ? inside(v) : { s: 1, x: 0, y: 0 }, true)
  }

  return (
    <div ref={root} role="dialog" aria-modal="true" aria-label={label} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}
      className="animate-fade fixed inset-0 z-[70] grid touch-none select-none place-items-center overflow-hidden" style={{ backgroundColor: 'rgb(0 0 0 / .96)' }}>
      <img ref={pic} src={shown} alt={label} draggable={false} className="max-h-[100dvh] min-w-[min(100vw,56dvh)] max-w-[100vw] object-contain" />
      <div className="safe-top absolute right-3 top-3"><button type="button" autoFocus aria-label="Fechar" onClick={onClose} className="press rounded-full bg-black/60 p-2.5 text-white"><X size={22} /></button></div>
    </div>
  )
}
