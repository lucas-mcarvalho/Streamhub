import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import { ChevronLeft, ChevronRight } from 'lucide-react'

/**
 * Rolagem para o lado com setas: cada uma aparece enquanto há o que ver daquele lado. Arrastar, a roda do mouse e o dedo
 * também rolam (dragScroll.ts).
 */
export function Scroller({ className, children, onEnd, row }: { className: string; children: ReactNode; onEnd?: () => void; row?: RefObject<HTMLDivElement> }) {
  const own = useRef<HTMLDivElement>(null)
  const box = row ?? own
  const [side, setSide] = useState({ left: false, right: false })
  const measure = () => {
    const el = box.current
    if (!el) return
    const left = el.scrollLeft > 4, right = el.scrollWidth - el.scrollLeft - el.clientWidth > 4
    setSide((s) => (s.left === left && s.right === right ? s : { left, right }))
  }
  useEffect(measure)
  useEffect(() => { window.addEventListener('resize', measure); return () => window.removeEventListener('resize', measure) }, [])
  const page = (dir: number) => box.current?.scrollBy({ left: dir * box.current.clientWidth * 0.8, behavior: 'smooth' })
  return (
    <div className="relative">
      <div ref={box} className={'no-scrollbar relative flex overflow-x-auto ' + className} onScroll={(e) => {
        measure()
        const el = e.currentTarget
        if (el.scrollWidth - el.scrollLeft - el.clientWidth < 700) onEnd?.()
      }}>{children}</div>
      {side.left && <button type="button" aria-label="Anteriores" tabIndex={-1} onClick={() => page(-1)} className="side-arrow left-2"><ChevronLeft size={26} /></button>}
      {side.right && <button type="button" aria-label="Próximos" tabIndex={-1} onClick={() => page(1)} className="side-arrow right-2"><ChevronRight size={26} /></button>}
    </div>
  )
}
