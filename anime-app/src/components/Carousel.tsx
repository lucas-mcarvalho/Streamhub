import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import { Link } from 'react-router-dom'
import { ChevronLeft, ChevronRight } from 'lucide-react'
import type { Anime } from '../lib/anilist'
import { isDesktop } from '../lib/native'
import { Img } from './ui'

// recortes guardados pelo carrossel antigo
if ('caches' in window) caches.delete('recorte-1').catch(() => undefined)

/**
 * Rolagem para o lado com setas: cada uma aparece enquanto há o que ver daquele lado. Arrastar, a roda do mouse e o dedo
 * também rolam (desktop/dragScroll.ts; no celular é a rolagem do próprio sistema).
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
      {isDesktop && side.left && <button type="button" aria-label="Anteriores" tabIndex={-1} onClick={() => page(-1)} className="side-arrow left-2"><ChevronLeft size={26} /></button>}
      {isDesktop && side.right && <button type="button" aria-label="Próximos" tabIndex={-1} onClick={() => page(1)} className="side-arrow right-2"><ChevronRight size={26} /></button>}
    </div>
  )
}

/** Topo do Início no celular: as capas dos animes em alta, lado a lado. Clicar numa abre o anime. */
export default function Carousel({ items }: { items?: Anime[] }) {
  return (
    <section data-guide="carrossel" className="covers safe-top">
      <h2 className="sr-only">Em alta agora</h2>
      <Scroller className="covers-row">
        {items ? items.filter((a) => a.cover).map((a) => (
          <Link key={a.id} to={`/anime/${a.id}`} state={{ preview: a }} title={a.title} aria-label={a.title} className="cover press"><Img src={a.cover} className="h-full w-full" /></Link>
        )) : Array.from({ length: 8 }, (_, i) => <div key={i} className="cover shimmer" />)}
        {items && <Link to="/explorar/trending" className="cover press grid place-items-center text-sm font-semibold text-accent-400">Ver tudo</Link>}
      </Scroller>
    </section>
  )
}
