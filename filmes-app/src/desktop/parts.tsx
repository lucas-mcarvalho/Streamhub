import { useRef, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { ChevronLeft, ChevronRight, Play, X } from 'lucide-react'
import { meta, type MetaPreview } from '../lib/addons'
import { titleLink } from '../components/cards'
import { Img } from '../components/ui'
import type { Progress } from '../lib/store'
import { usePeek, usePeekRow, type Peeked } from './Peek'

export const previewOf = (ref: string, title: string, poster?: string, background?: string): MetaPreview => {
  const [type, id] = ref.split('|')
  return { type, id, name: title, poster, background }
}

const factsOf = (m: MetaPreview & { genres?: string[] }) => [m.type === 'movie' ? 'Filme' : 'Série', m.releaseInfo, m.imdbRating ? `★ ${m.imdbRating}` : '', m.genres?.slice(0, 2).join(', ')].filter(Boolean).join(' · ')
const peekOf = (m: MetaPreview): Peeked => ({
  to: titleLink(m), saved: { ref: `${m.type}|${m.id}`, title: m.name, cover: m.poster, banner: m.background }, meta: m.releaseInfo ? factsOf(m) : undefined, text: m.description,
  load: m.description && m.background ? undefined : async () => { const d = await meta(m.type, m.id); return { text: d.description, banner: d.background, meta: factsOf(d) } },
})

/** Cartaz 2:3, como na TV: ao passar o mouse (ou focar) cresce, ganha borda branca e vira o destaque. */
export function Card({ m, onFocus, progress, sub }: { m: MetaPreview; onFocus?: (m: MetaPreview) => void; progress?: number; sub?: string }) {
  const peek = usePeek(peekOf(m))
  return (
    <Link to={titleLink(m)} {...peek} className="w-[140px] shrink-0 outline-none" onMouseEnter={() => onFocus?.(m)} onFocus={() => onFocus?.(m)}>
      <div className="tv-card aspect-[2/3]">
        {!m.poster && <span className="absolute inset-0 grid place-items-center p-2 text-center text-sm font-semibold">{m.name}</span>}
        {m.poster && <Img src={m.poster} alt={m.name} className="h-full w-full" />}
        {!!progress && <Bar value={progress} />}
      </div>
      {sub != null && <><p className="mt-2 truncate text-sm font-semibold">{m.name}</p><p className="truncate text-xs text-accent-400">{sub}</p></>}
    </Link>
  )
}

export const Bar = ({ value }: { value: number }) => (
  <span className="absolute inset-x-0 bottom-0 h-1 bg-white/30"><span className="block h-full bg-accent-500" style={{ width: `${Math.max(3, Math.min(100, value))}%` }} /></span>
)

/** Cartão 16:9 de "Continuar assistindo". */
export function WideCard({ p, onFocus, onRemove }: { p: Progress; onFocus?: (m: MetaPreview) => void; onRemove: () => void }) {
  const m = previewOf(p.ref, p.title, p.cover, p.banner)
  const sub = p.episode != null ? (p.finished ? 'Próximo episódio' : p.episodeTitle ?? `Episódio ${p.episode}`) : p.finished ? 'Visto' : 'Filme'
  const left = !p.finished && p.duration ? Math.round((p.duration - p.position) / 60) : 0
  const rest = left >= 60 ? `Restam ${Math.floor(left / 60)} h ${left % 60} min` : left > 0 ? `Restam ${left} min` : ''
  return (
    <div className="group/w relative w-[232px] shrink-0">
      <Link to={titleLink(m) + (p.episode != null ? '?continuar=1' : '')} className="block outline-none" onMouseEnter={() => onFocus?.(m)} onFocus={() => onFocus?.(m)}>
        <div className="tv-card aspect-video"><Img src={p.banner ?? p.cover} className="h-full w-full" /><span className="absolute inset-0 grid place-items-center"><span className="rounded-full bg-black/55 p-2.5 text-white"><Play size={18} className="fill-current" /></span></span><Bar value={p.finished ? 100 : p.duration ? (p.position / p.duration) * 100 : 0} /></div>
        <p className="mt-2 truncate text-sm font-semibold">{p.title}</p>
        <p className="truncate text-xs text-muted">{[p.episode != null ? sub : '', rest].filter(Boolean).join(' · ') || sub}</p>
      </Link>
      <button aria-label="Tirar de Continuar assistindo" onClick={onRemove} className="absolute right-2 top-2 rounded-full bg-black/70 p-1.5 text-white opacity-0 focus:opacity-100 group-hover/w:opacity-100"><X size={14} /></button>
    </div>
  )
}

/** Fileira horizontal com setas; perto do fim pede mais títulos. */
export function Strip({ title, sub, children, onEnd }: { title: string; sub?: string; children: ReactNode; onEnd?: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  const wrap = usePeekRow(ref)
  const page = (dir: number) => ref.current?.scrollBy({ left: dir * ref.current.clientWidth * 0.85, behavior: 'smooth' })
  const arrow = 'absolute top-0 bottom-0 z-10 hidden w-11 place-items-center bg-canvas/75 text-fg group-hover/s:grid'
  return (
    <section className="group/s mb-3">
      <h2 className="display mb-0.5 ml-8 border-l-[3px] border-accent-500 pl-2.5 text-[22px]">{title}{sub && <span className="ml-2.5 text-sm font-normal text-muted">{sub}</span>}</h2>
      <div className="relative">
        <button aria-label="Anteriores" tabIndex={-1} onClick={() => page(-1)} className={arrow + ' left-0'}><ChevronLeft /></button>
        <div ref={ref} className="no-scrollbar relative flex scroll-px-8 gap-3.5 overflow-x-auto px-8 py-3"
          onScroll={(e) => { const el = e.currentTarget; if (el.scrollWidth - el.scrollLeft - el.clientWidth < 700) onEnd?.() }}>
          {wrap(children)}
        </div>
        <button aria-label="Próximos" tabIndex={-1} onClick={() => page(1)} className={arrow + ' right-0'}><ChevronRight /></button>
      </div>
    </section>
  )
}

/** A arte do título na tela inteira, escurecida à esquerda (textos) e embaixo (fileiras). */
export function Backdrop({ url }: { url?: string }) {
  return (
    <div className="pointer-events-none fixed inset-0 -z-10">
      {url && <Img key={url} src={url} className="h-full w-full" />}
      <div className="tv-shade absolute inset-0" />
    </div>
  )
}

export const primary = 'inline-flex items-center gap-2 rounded-lg bg-accent-500 px-5 py-2.5 text-sm font-bold text-onaccent hover:brightness-110 disabled:opacity-50'
export const secondary = 'inline-flex items-center gap-2 rounded-lg bg-surface2 px-5 py-2.5 text-sm font-semibold hover:bg-fg hover:text-canvas'
