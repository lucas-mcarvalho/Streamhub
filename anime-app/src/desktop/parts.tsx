import { useRef, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { ChevronLeft, ChevronRight, Play, X } from 'lucide-react'
import { details, genrePt, synopsisPt, type Anime } from '../lib/anilist'
import { meta } from '../lib/addons'
import { Img, Score } from '../components/ui'
import { getSettings, type Progress } from '../lib/store'
import { usePeek, usePeekRow, type Peeked } from './Peek'

export const linkOf = (ref: string) => (ref.startsWith('anilist:') ? `/anime/${ref.slice(8)}` : `/titulo/${ref.split('|').map(encodeURIComponent).join('/')}`)

const refOf = (to: string) => (to.startsWith('/anime/') ? 'anilist:' + to.slice(7) : to.split('/').slice(2).map(decodeURIComponent).join('|'))
const plain = (t?: string) => t?.replace(/<[^>]+>/g, ' ').trim()
/** Prévia de um anime: a sinopse não vem nas fileiras, então é buscada (e traduzida, como na página) quando ela abre. */
function peekOf(to: string, title: string, cover?: string, sub?: string, a?: Anime): Peeked {
  const id = to.startsWith('/anime/') ? Number(to.slice(7)) : 0
  return {
    to, state: a && { preview: a }, saved: { ref: refOf(to), title, cover, banner: a?.banner }, meta: a ? [sub, a.genres.slice(0, 2).map(genrePt).join(', ')].filter(Boolean).join(' · ') : sub || undefined,
    load: id ? async () => {
      const d = await details(id)
      const text = getSettings().translate ? await synopsisPt(d).catch(() => d.description) : d.description
      return { text: plain(text), banner: d.banner, meta: [d.year, d.genres.slice(0, 2).map(genrePt).join(', ')].filter(Boolean).join(' · ') }
    } : async () => { const [type, ...rest] = refOf(to).split('|'); const m = await meta(type, rest.join('|')); return { text: m.description, banner: m.background, meta: m.releaseInfo } },
  }
}

/** Cartaz 2:3: ao passar o mouse (ou focar) cresce e ganha borda branca. */
export function Card({ to, title, cover, score, sub, progress, anime }: { to: string; title: string; cover?: string; score?: number; sub?: string; progress?: number; anime?: Anime }) {
  const state = anime && { preview: anime }
  const peek = usePeek(peekOf(to, title, cover, sub, anime))
  return (
    <Link to={to} state={state} {...peek} className="w-[150px] shrink-0 outline-none">
      <div className="tv-card aspect-[2/3]">
        {cover && <Img src={cover} alt={title} className="h-full w-full" />}
        <div className="absolute left-1.5 top-1.5"><Score value={score} /></div>
        {!!progress && <Bar value={progress} />}
      </div>
      <p className="mt-2 line-clamp-2 text-[13px] font-semibold leading-snug">{title}</p>
      {sub && <p className="truncate text-xs text-muted">{sub}</p>}
    </Link>
  )
}

export const animeCard = (a: Anime) => <Card key={a.id} to={`/anime/${a.id}`} title={a.title} cover={a.cover} score={a.score} anime={a}
  sub={[a.year, a.format === 'MOVIE' ? 'Filme' : a.episodes ? `${a.episodes} ep.` : a.nextEpisode ? `${a.nextEpisode - 1} ep.` : ''].filter(Boolean).join(' · ')} />

export const Bar = ({ value }: { value: number }) => (
  <span className="absolute inset-x-0 bottom-0 h-1 bg-white/30"><span className="block h-full bg-accent-500" style={{ width: `${Math.max(3, Math.min(100, value))}%` }} /></span>
)

/** Cartão 16:9 de "Continuar assistindo". */
export function WideCard({ p, onRemove }: { p: Progress; onRemove: () => void }) {
  const to = p.ref.startsWith('anilist:') ? `${linkOf(p.ref)}?ep=${p.finished ? (p.episode ?? 0) + 1 : p.episode ?? ''}` : linkOf(p.ref)
  const left = !p.finished && p.duration ? Math.round((p.duration - p.position) / 60) : 0
  const sub = [p.episode != null ? (p.finished ? `Próximo: episódio ${p.episode + 1}` : `Episódio ${p.episode}`) : 'Filme', left > 0 ? `Restam ${left} min` : ''].filter(Boolean).join(' · ')
  return (
    <div className="group/w relative w-[232px] shrink-0">
      <Link to={to} className="block outline-none">
        <div className="tv-card aspect-video"><Img src={p.banner ?? p.cover} className="h-full w-full" /><span className="absolute inset-0 grid place-items-center"><span className="rounded-full bg-black/55 p-2.5 text-white"><Play size={18} className="fill-current" /></span></span><Bar value={p.finished ? 100 : p.duration ? (p.position / p.duration) * 100 : 0} /></div>
        <p className="mt-2 truncate text-sm font-semibold">{p.title}</p>
        <p className="truncate text-xs text-muted">{sub}</p>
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

export const primary = 'inline-flex items-center gap-2 rounded-lg bg-accent-500 px-5 py-2.5 text-sm font-bold text-onaccent hover:brightness-110 disabled:opacity-50'
export const secondary = 'inline-flex items-center gap-2 rounded-lg bg-surface2 px-5 py-2.5 text-sm font-semibold hover:bg-fg hover:text-canvas'
