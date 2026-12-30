import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { CheckCircle2, Play } from 'lucide-react'
import { meta, type Meta, type MetaPreview, type MetaVideo } from '../lib/addons'
import { minutes } from '../lib/catalog'
import { similar } from '../lib/recs'
import { HISTORY_KEY, LIST_KEY, WATCHED_KEY, getSettings, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { setPlayerListener } from '../lib/player'
import SourcesSheet, { lastAddon, type WatchCtx } from '../components/Sources'
import { arrived } from '../../../shared/flight'
import { ListIcon, Rating, ShrinkTop, TitleSkeleton, useLanding } from '../components/motion'
import { Chip, Img, Notice } from '../components/ui'
import { Bar, Card, primary, secondary, Strip } from './parts'

// Mesma lógica de pages/AddonTitle.tsx (celular), com o desenho da tela de título da TV.
const released = (v: MetaVideo) => !v.released || new Date(v.released).getTime() <= Date.now() + 12 * 3600_000
const epLabel = (v: MetaVideo) => `T${v.season ?? 1} · E${v.episode ?? '?'}`


function SimilarRow({ type, id, title }: { type: string; id: string; title: string }) {
  const [items, setItems] = useState<MetaPreview[]>()
  useEffect(() => {
    if (type === 'movie' || type === 'series') similar({ type, id, title }).then(setItems).catch(() => undefined)
  }, [type, id, title])
  if (!items?.length) return null
  return <Strip title={type === 'movie' ? 'Filmes parecidos' : 'Séries parecidas'}>{items.map((x) => <Card key={x.id} m={x} />)}</Strip>
}

export default function Title() {
  const { type = 'movie', id = '' } = useParams()
  const [params, setParams] = useSearchParams()
  const nav = useNavigate()
  const [m, setM] = useState<Meta & { addon: string }>()
  const [error, setError] = useState<string>()
  const top = useRef<HTMLDivElement>(null)
  const cover = useRef<HTMLDivElement>(null)
  useLanding(cover, !!m)
  const [season, setSeason] = useState<number>()
  const [watch, setWatch] = useState<{ v?: MetaVideo; auto?: string }>()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [watchedAll] = useStored<Record<string, number[]>>(WATCHED_KEY, {})
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const ref = `${type}|${id}`

  useEffect(() => { meta(type, id).then(setM).catch((e) => setError((e as Error).message)) }, [type, id])

  // em ordem de exibição, com os especiais (temporada 0) no fim: o "episódio" de cada um é a posição nesta lista
  const videos = useMemo(() => (m?.videos ?? []).slice().sort((a, b) => {
    const sa = a.season || 1000, sb = b.season || 1000
    return sa - sb || (a.episode ?? 0) - (b.episode ?? 0)
  }), [m])
  const seasons = [...new Set(videos.map((v) => v.season ?? 0))].sort((a, b) => (a === 0 ? 1 : b === 0 ? -1 : a - b))
  const order = (v: MetaVideo) => videos.indexOf(v) + 1
  const progress = history[ref]
  const watched = new Set(watchedAll[ref] ?? [])
  /** Onde continuar: o episódio em andamento, o seguinte ao último visto ou o primeiro não visto. */
  const nextUp = (() => {
    if (!videos.length) return undefined
    if (progress?.episode != null) {
      const v = videos[progress.finished ? progress.episode : progress.episode - 1]
      if (v && v.season !== 0 && released(v)) return v
    }
    return videos.find((v) => v.season !== 0 && released(v) && !watched.has(order(v))) ?? videos.find((v) => v.season !== 0) ?? videos[0]
  })()
  const cur = season ?? nextUp?.season ?? seasons.find((s) => s > 0) ?? seasons[0]
  const shown = videos.filter((v) => (v.season ?? 0) === cur)

  useEffect(() => {
    setPlayerListener((c, r) => {
      if (r.ref !== ref || r.episode == null) return
      const next = videos[r.episode]   // episode = posição (1…) na lista de vídeos
      if (next && next.season !== 0 && released(next) && (c.next || (c.ended && getSettings().autoNext))) setWatch({ v: next, auto: lastAddon(ref) ?? undefined })
    })
    return () => setPlayerListener(null)
  }, [ref, videos])

  // "Continuar assistindo" do Início: abre direto as fontes do episódio
  useEffect(() => {
    if (params.get('continuar') && nextUp && !watch) { setWatch({ v: nextUp }); setParams({}, { replace: true }) }
  }, [nextUp?.id]) // eslint-disable-line react-hooks/exhaustive-deps

  if (error) return <div className="safe-top p-4 pt-14"><Notice text={`Não deu para abrir: ${error}`} action={<button className={secondary} onClick={() => nav(-1)}>Voltar</button>} /></div>
  if (!m) return <div className="min-h-screen pb-16"><TitleSkeleton art="h-[220px]" pull="-mt-24" wide /></div>

  const series = type !== 'movie' && videos.length > 0
  const saved = mylist.some((x) => x.ref === ref)
  const runtime = minutes(m.runtime)
  const year = parseInt(m.releaseInfo ?? '', 10) || undefined
  const imdb = m.imdb_id ?? (m.id.startsWith('tt') ? m.id : undefined)
  const ctxFor = (v?: MetaVideo): WatchCtx => {
    const n = v ? order(v) : undefined
    const ids = v
      ? [v.id, imdb && v.season != null && v.episode != null ? `${imdb}:${v.season}:${v.episode}` : '', v.season != null && v.episode != null ? `${m.id}:${v.season}:${v.episode}` : '']
      : [imdb ?? '', m.id]
    const title = v ? v.title ?? v.name : undefined
    return {
      ref, title: m.name, cover: m.poster, banner: m.background,
      label: v ? [epLabel(v), title].filter(Boolean).join(' · ') : 'Filme',
      episode: n, episodeTitle: v ? [epLabel(v), title].filter(Boolean).join(' · ') : undefined,
      types: [type], ids: [...new Set(ids.filter(Boolean))], hasNext: n != null && n < videos.length && videos[n].season !== 0 && released(videos[n]),
      runtimeMin: runtime, titles: [m.name], year,
      season: v?.season || undefined, seasonEpisode: v?.episode,
    }
  }
  const pct = progress && !progress.finished && progress.duration ? Math.min(100, (progress.position / progress.duration) * 100) : 0
  const resume = series && nextUp ? (progress?.episode != null ? `Continuar ${epLabel(nextUp)}` : `Assistir ${epLabel(nextUp)}`) : progress && !progress.finished && pct > 1 ? 'Continuar' : 'Assistir'
  return (
    <div className="min-h-screen pb-16">
      <ShrinkTop head={top} title={m.name} cover={m.poster} />
      <div ref={top} className="relative">
      <div data-art className="relative h-[220px] overflow-hidden">
        {(m.background ?? m.poster) && <Img src={(m.background ?? m.poster)!} className="h-full w-full" />}
        <div className="absolute inset-0 bg-gradient-to-t from-canvas via-canvas/40 to-transparent" />
      </div>
      <div className="relative -mt-24 flex gap-7 px-8">
        <div ref={cover} data-flight-target className="aspect-[2/3] w-[180px] shrink-0 self-start overflow-hidden rounded-xl bg-surface2 shadow-2xl">{m.poster && <Img src={m.poster} onReady={arrived} className="h-full w-full" />}</div>
        <div className="min-w-0 max-w-2xl flex-1 pt-6">
        <h1 className="display text-5xl">{m.name}</h1>
        <div className="mt-3 flex flex-wrap items-center gap-2.5 text-sm text-muted">
          <span className="rounded-full bg-accent-500 px-2.5 py-0.5 text-xs font-semibold text-onaccent">{type === 'movie' ? 'Filme' : 'Série'}</span>
          {Number(m.imdbRating) > 0 && <span className="flex items-center gap-2 font-bold text-yellow-400">IMDb<Rating value={Number(m.imdbRating)} /></span>}
          {m.releaseInfo && <span>{m.releaseInfo}</span>}
          {runtime && type === 'movie' && <span>{runtime >= 60 ? `${Math.floor(runtime / 60)}h ${runtime % 60}min` : `${runtime} min`}</span>}
          {m.ageRating && <span>{m.ageRating}</span>}
          {!!m.genres?.length && <span>{m.genres.slice(0, 3).join(' · ')}</span>}
        </div>
        {m.description && <p className="mt-3 line-clamp-5 text-sm leading-5 text-fg/85">{m.description}</p>}
        <div className="mt-5 flex gap-3">
          <button className={primary} onClick={() => series ? setWatch({ v: nextUp }) : document.getElementById('fontes')?.scrollIntoView({ behavior: 'smooth' })}>
            <Play size={17} className="fill-current" />{resume}{pct > 1 && !series ? ` · ${Math.round(pct)}%` : ''}
          </button>
          <button className={secondary} onClick={() => toggleList({ ref, title: m.name, cover: m.poster, banner: m.background })}>
            <ListIcon on={saved} size={17} />{saved ? 'Na minha lista' : 'Minha lista'}
          </button>
        </div>
        </div>
      </div>
      </div>
      <div className="mt-9">
        {(!!m.director?.length || !!m.cast?.length) && (
          <div className="mb-6 flex flex-wrap gap-x-12 gap-y-3 px-8 text-sm text-muted">
            {!!m.director?.length && <div><h3 className="display text-lg text-fg">Direção</h3>{m.director.slice(0, 3).join(', ')}</div>}
            {!!m.cast?.length && <div><h3 className="display text-lg text-fg">Elenco</h3>{m.cast.slice(0, 6).join(', ')}</div>}
          </div>
        )}
        {!series && <section id="fontes" className="mb-8 scroll-mt-20 px-8"><SourcesSheet inline ctx={ctxFor()} onClose={() => undefined} /></section>}
        {series && (
          <>
            {seasons.length > 1 && (
              <div className="no-scrollbar mb-3 flex gap-2 overflow-x-auto px-8">
                {seasons.map((s) => <Chip key={s} on={cur === s} onClick={() => setSeason(s)}>{s === 0 ? 'Especiais' : `Temporada ${s}`}</Chip>)}
              </div>
            )}
            <Strip title="Episódios" key={cur}>
              {shown.map((v) => {
                const out = released(v)
                const here = progress?.episode === order(v) && !progress.finished
                return (
                  <button key={v.id} disabled={!out} onClick={() => setWatch({ v })} className={`w-[232px] shrink-0 self-start text-left outline-none ${out ? '' : 'opacity-50'}`}>
                    <div className="tv-card aspect-video">
                      {v.thumbnail ? <Img src={v.thumbnail} className="h-full w-full" /> : <span className="grid h-full place-items-center text-2xl font-black text-muted/50">{v.episode ?? '•'}</span>}
                      {watched.has(order(v)) && <CheckCircle2 size={18} className="absolute right-2 top-2 text-emerald-400" />}
                      {here && progress.duration > 0 && <Bar value={(progress.position / progress.duration) * 100} />}
                    </div>
                    <p className="mt-2 line-clamp-1 text-sm font-semibold">{v.episode != null ? `${v.episode}. ` : ''}{v.title ?? v.name ?? 'Episódio'}</p>
                    {v.released && <p className="text-xs text-muted">{out ? '' : 'Estreia em '}{new Date(v.released).toLocaleDateString('pt-BR')}</p>}
                    {v.overview && <p className="mt-0.5 line-clamp-2 text-xs text-muted">{v.overview}</p>}
                  </button>
                )
              })}
            </Strip>
          </>
        )}
        <SimilarRow type={type} id={id} title={m.name} />
      </div>
      {watch && <SourcesSheet key={(watch.v?.id ?? 'm') + (watch.auto ?? '')} ctx={ctxFor(watch.v)} autoAddon={watch.auto} onClose={() => setWatch(undefined)} />}
    </div>
  )
}
