import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { ChevronRight } from 'lucide-react'
import type { Anime } from '../lib/anilist'
import type { MetaPreview } from '../lib/addons'
import { Img, Score } from './ui'

/** Pôster de um anime (AniList) ou de um título de catálogo de addon. */
export function Poster({ to, title, cover, score, badge, sub, wide, state }: { to: string; title: string; cover?: string; score?: number; badge?: ReactNode; sub?: string; wide?: boolean; /** o que a página já pode mostrar enquanto carrega */ state?: unknown }) {
  return (
    <Link to={to} state={state} className={`press block shrink-0 ${wide ? 'w-full' : 'row-poster'}`}>
      <div className="relative aspect-[2/3] overflow-hidden rounded-xl">
        <Img src={cover} alt={title} className="h-full w-full" />
        <div className="absolute left-1.5 top-1.5"><Score value={score} /></div>
        {badge && <div className="absolute bottom-1.5 left-1.5">{badge}</div>}
      </div>
      <p className="mt-1.5 line-clamp-2 text-xs font-semibold leading-snug">{title}</p>
      {sub && <p className="truncate text-[11px] text-muted">{sub}</p>}
    </Link>
  )
}

export const animePoster = (a: Anime, wide = false) =>
  <Poster key={a.id} to={`/anime/${a.id}`} title={a.title} cover={a.cover} score={a.score} wide={wide} state={{ preview: a }}
    sub={[a.year, a.format === 'MOVIE' ? 'Filme' : a.episodes ? `${a.episodes} ep.` : a.nextEpisode ? `${a.nextEpisode - 1} ep.` : ''].filter(Boolean).join(' · ')} />

export const metaPoster = (m: MetaPreview, wide = false) =>
  <Poster key={m.type + m.id} to={`/titulo/${encodeURIComponent(m.type)}/${encodeURIComponent(m.id)}`} title={m.name} cover={m.poster} wide={wide} sub={m.releaseInfo} />

/** Fileira horizontal com título (e "ver tudo"). */
export function Row({ title, children, more, loading }: { title: ReactNode; children?: ReactNode; more?: string; loading?: boolean }) {
  return (
    <section className="mt-6">
      <div className="mb-2 flex items-center justify-between px-4">
        <h2 className="min-w-0 text-[17px] font-bold"><span className="min-w-0">{title}</span></h2>
        {more && <Link to={more} className="ml-3 flex shrink-0 items-center text-xs font-semibold text-accent-400">Ver tudo<ChevronRight size={14} /></Link>}
      </div>
      <div className="no-scrollbar flex gap-3 overflow-x-auto px-4 pb-1">
        {loading ? Array.from({ length: 4 }, (_, i) => <div key={i} className="shimmer row-poster aspect-[2/3] shrink-0 rounded-xl" />) : children}
      </div>
    </section>
  )
}

export function Grid({ children }: { children: ReactNode }) {
  return <div className="grid grid-cols-3 gap-x-3 gap-y-4 px-4 sm:grid-cols-4 md:grid-cols-6">{children}</div>
}

/** Cabeçalho de página simples. */
export function PageHeader({ title, right, sub }: { title: string; right?: ReactNode; sub?: string }) {
  return (
    <header className="safe-top sticky top-0 z-30 border-b border-line/40 bg-canvas/90 backdrop-blur">
      <div className="flex items-center gap-3 px-4 py-3">
        <div className="min-w-0 flex-1"><h1 className="text-xl font-extrabold">{title}</h1>{sub && <p className="text-xs text-muted">{sub}</p>}</div>
        {right}
      </div>
    </header>
  )
}
