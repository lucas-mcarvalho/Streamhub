import { useEffect, useLayoutEffect, useRef, type ReactNode } from 'react'
import { Loader2, Star, X } from 'lucide-react'
import { animate, reduced, springTo } from '../../../shared/motion'
import { isDesktop } from '../lib/native'

/** Peças visuais do app (seguem o tema: cores pelas variáveis CSS). */

export const btn = 'press inline-flex items-center justify-center gap-2 rounded-xl bg-accent-500 px-4 py-2.5 text-sm font-bold text-onaccent shadow-lg shadow-accent-500/25 disabled:opacity-50'
export const btnGhost = 'press inline-flex items-center justify-center gap-2 rounded-xl border border-line bg-surface2/70 px-4 py-2.5 text-sm font-semibold text-fg disabled:opacity-50'
export const input = 'w-full rounded-xl border border-line bg-surface px-4 py-3 text-sm text-fg outline-none placeholder:text-muted focus:border-accent-500'
export const card = 'rounded-2xl border border-line/60 bg-surface'

export function Spinner({ label, className = '' }: { label?: string; className?: string }) {
  return <div className={`flex items-center justify-center gap-2 py-6 text-sm text-muted ${className}`}><Loader2 size={18} className="animate-spin text-accent-400" />{label}</div>
}

export function Notice({ text, action }: { text: string; action?: ReactNode }) {
  return <div className={`${card} p-4 text-sm text-muted`}>{text}{action && <div className="mt-3">{action}</div>}</div>
}

export function Chip({ children, on, onClick, role }: { children: ReactNode; on?: boolean; onClick?: () => void; role?: 'tab' }) {
  return (
    <button type="button" role={role} aria-selected={role && !!on} onClick={onClick}
      className={`press shrink-0 whitespace-nowrap rounded-full px-3.5 py-1.5 text-xs font-semibold ${on ? 'bg-accent-500 text-onaccent' : 'bg-surface2 text-fg/85'}`}>{children}</button>
  )
}

export function Pill({ children, tone = 'plain' }: { children: ReactNode; tone?: 'plain' | 'accent' | 'good' | 'warn' | 'bad' }) {
  const cls = { plain: 'bg-fg/10 text-fg/80', accent: 'bg-accent-500/15 text-accent-400', good: 'bg-emerald-500/15 text-emerald-500', warn: 'bg-amber-500/15 text-amber-500', bad: 'bg-red-500/15 text-red-500' }[tone]
  return <span className={`inline-flex items-center gap-1 whitespace-nowrap rounded-md px-1.5 py-0.5 text-[11px] font-bold ${cls}`}>{children}</span>
}

export function Score({ value }: { value?: number }) {
  if (!value) return null
  return <span className="inline-flex items-center gap-0.5 rounded-md bg-black/60 px-1.5 py-0.5 text-[11px] font-bold text-white backdrop-blur"><Star size={10} className="fill-amber-400 text-amber-400" />{value.toFixed(1).replace('.', ',')}</span>
}

/** Imagem com carregamento suave e um fundo enquanto não chega. */
export function Img({ src, alt = '', className = '', onReady }: { src?: string; alt?: string; className?: string; onReady?: () => void }) {
  if (!src) return <div className={`shimmer ${className}`} />
  return <img src={src} alt={alt} loading="lazy" decoding="async" className={`bg-surface2 object-cover ${className}`}
    onLoad={(e) => { e.currentTarget.classList.add('animate-fade'); onReady?.() }} onError={(e) => { e.currentTarget.style.visibility = 'hidden'; onReady?.() }} />
}

/**
 * Painel que sobe de baixo (padrão de app de celular) e segue o dedo: para cima abre inteiro, para baixo fecha.
 * {@code tall}: alto, abre primeiro até uns dois terços. Fecha também no X, tocando fora ou no voltar do Android.
 */
export function Sheet({ title, subtitle, onClose, children, tall = false }: { title: ReactNode; subtitle?: ReactNode; onClose: () => void; children: ReactNode; tall?: boolean }) {
  const close = useRef(onClose)
  close.current = onClose
  const box = useRef<HTMLDivElement>(null)
  const scroller = useRef<HTMLDivElement>(null)
  /** quanto o painel está para baixo do lugar em que fica inteiro, em pixels */
  const y = useRef<number>()
  const isTall = useRef(tall)
  isTall.current = tall
  useEffect(() => {
    const prev = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const back = () => { close.current(); return true }
    backStack.push(back)
    return () => { document.body.style.overflow = prev; const i = backStack.lastIndexOf(back); if (i >= 0) backStack.splice(i, 1) }
  }, [])

  const stop = useRef(() => {})
  const put = (v: number) => { y.current = v; box.current!.style.transform = v ? `translateY(${v.toFixed(1)}px)` : '' }
  const go = (to: number, velocity = 0, end?: () => void) => { stop.current(); stop.current = springTo('sheet', y.current ?? 0, to, velocity, put, end) }
  /** Onde o painel descansa antes de ser puxado até em cima. Na tela deitada não sobra altura: já abre inteiro. */
  const rest = () => (isTall.current && window.innerHeight > 520 ? box.current!.offsetHeight * 0.32 : 0)

  useLayoutEffect(() => {
    if (isDesktop) return
    if (y.current == null) {
      if (reduced()) animate(box.current!, [])
      put(box.current!.offsetHeight)
    }
    go(rest())
    return () => stop.current()
  }, [tall]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const el = box.current
    if (isDesktop || !el) return
    let t: { x: number; y: number; from: number; inside: boolean; on?: boolean; points: { t: number; y: number }[] } | null = null
    const start = (e: TouchEvent) => {
      if (e.touches.length > 1) { t = null; return }
      const p = e.touches[0]
      stop.current()
      t = { x: p.clientX, y: p.clientY, from: y.current ?? 0, inside: !!scroller.current?.contains(e.target as Node), points: [{ t: e.timeStamp, y: p.clientY }] }
    }
    const move = (e: TouchEvent) => {
      if (!t) return
      const p = e.touches[0], dx = p.clientX - t.x, dy = p.clientY - t.y
      if (t.on === undefined) {
        if (Math.hypot(dx, dy) < 6) return
        // o conteúdo rola normalmente quando o painel já está inteiro; para baixo, só arrasta se ele estiver no começo
        t.on = Math.abs(dy) > Math.abs(dx) && (!t.inside || (t.from > 1 ? true : dy > 0 && scroller.current!.scrollTop <= 0))
        if (t.on) t.y = p.clientY
      }
      if (!t.on) return
      e.preventDefault()
      t.points.push({ t: e.timeStamp, y: p.clientY })
      while (t.points.length > 2 && t.points[0].t < e.timeStamp - 90) t.points.shift()
      put(Math.max(0, t.from + p.clientY - t.y))
    }
    const end = (e: TouchEvent) => {
      const was = t
      t = null
      if (!was) return
      const first = was.points[0], last = was.points[was.points.length - 1]
      const v = was.on && e.timeStamp - last.t < 80 ? ((last.y - first.y) / Math.max(8, last.t - first.t)) * 1000 : 0
      const h = el.offsetHeight, at = (y.current ?? 0) + v * 0.16
      const stops = [0, rest(), h].sort((a, b) => Math.abs(a - at) - Math.abs(b - at))
      if (!was.on) { go(was.from <= 1 ? 0 : rest()); return }
      if (stops[0] === h) go(h, v, () => close.current())
      else go(stops[0], v)
    }
    const again = () => go((y.current ?? 0) > 1 ? rest() : 0)
    el.addEventListener('touchstart', start, { passive: true })
    el.addEventListener('touchmove', move, { passive: false })
    el.addEventListener('touchend', end)
    el.addEventListener('touchcancel', end)
    window.addEventListener('resize', again)
    return () => {
      el.removeEventListener('touchstart', start); el.removeEventListener('touchmove', move)
      el.removeEventListener('touchend', end); el.removeEventListener('touchcancel', end); window.removeEventListener('resize', again)
    }
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center overflow-hidden bg-black/60 animate-fade" onClick={onClose}>
      <div ref={box} role="dialog" aria-modal="true" onClick={(e) => e.stopPropagation()}
        className={`safe-bottom flex w-full max-w-2xl flex-col rounded-t-3xl border-t border-line/60 bg-canvas ${tall ? 'h-[92dvh]' : 'max-h-[88dvh]'}`}>
        <div className="mx-auto mt-2 h-1.5 w-10 shrink-0 rounded-full bg-line" />
        <div className="flex items-start gap-3 px-5 pb-3 pt-3">
          <div className="min-w-0 flex-1"><h2 className="text-lg font-bold leading-tight">{title}</h2>{subtitle && <div className="mt-0.5 text-xs text-muted">{subtitle}</div>}</div>
          <button onClick={onClose} aria-label="Fechar" className="press rounded-full bg-surface2 p-2 text-muted"><X size={18} /></button>
        </div>
        <div ref={scroller} className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-5 pb-6">{children}</div>
      </div>
    </div>
  )
}

/** Pilha do botão voltar do Android: painéis abertos fecham antes de a tela voltar. */
export const backStack: (() => boolean)[] = []
