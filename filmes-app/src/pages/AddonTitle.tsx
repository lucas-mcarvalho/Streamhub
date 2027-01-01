import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { ArrowLeft, CheckCircle2, Clock, Play } from 'lucide-react'
import { meta, type Meta, type MetaPreview, type MetaVideo } from '../lib/addons'
import { minutes } from '../lib/catalog'
import { similar } from '../lib/recs'
import { metaPoster, Row } from '../components/cards'
import { HISTORY_KEY, LIST_KEY, WATCHED_KEY, getSettings, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { setPlayerListener } from '../lib/player'
import SourcesSheet, { lastAddon, type WatchCtx } from '../components/Sources'
import { arrived } from '../../../shared/flight'
import { ListIcon, Rating, ShrinkTop, TitleSkeleton, useLanding } from '../components/motion'
import { btn, btnGhost, Chip, Img, Notice, Pill } from '../components/ui'
import { ZoomImage } from '../components/ImageViewer'

const released = (v: MetaVideo) => !v.released || new Date(v.released).getTime() <= Date.now() + 12 * 3600_000
const epLabel = (v: MetaVideo) => `T${v.season ?? 1} · E${v.episode ?? '?'}`

/** Página de um filme ou série: detalhes, temporadas e episódios (do addon do TMDB, em português). */
/** "Filmes parecidos" / "Séries parecidas": o mesmo tema, pelos gêneros em comum. */
function Similar({ type, id, title }: { type: string; id: string; title: string }) {
  const [items, setItems] = useState<MetaPreview[]>()
  useEffect(() => {
    setItems(undefined)
    if (type !== 'movie' && type !== 'series') return
    similar({ type, id, title }).then(setItems).catch(() => setItems([]))
  }, [type, id, title])
  if (!items?.length) return null
  return <Row title={type === 'movie' ? 'Filmes parecidos' : 'Séries parecidas'}>{items.map((m) => metaPoster(m, false, true))}</Row>
}

export default function TitlePage() {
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
      if (r.ref !== ref) return
      // o player achou que a fonte é outro vídeo: as fontes abrem de novo (a errada fica no fim, com o aviso)
      if (c.verify === 'different' && !c.ended) { setWatch({ v: r.episode != null ? videos[r.episode - 1] : undefined }); return }
      if (r.episode == null) return
      const next = videos[r.episode]   // episode = posição (1…) na lista de vídeos
      if (next && next.season !== 0 && released(next) && (c.next || (c.ended && getSettings().autoNext))) setWatch({ v: next, auto: lastAddon(ref) ?? undefined })
    })
    return () => setPlayerListener(null)
  }, [ref, videos])

  // "Continuar assistindo" do Início: abre direto as fontes do episódio
  useEffect(() => {
    if (params.get('continuar') && nextUp && !watch) { setWatch({ v: nextUp }); setParams({}, { replace: true }) }
  }, [nextUp?.id]) // eslint-disable-line react-hooks/exhaustive-deps

  if (error) return <div className="safe-top p-4 pt-14"><Notice text={`Não deu para abrir: ${error}`} action={<button className={btnGhost} onClick={() => nav(-1)}>Voltar</button>} /></div>
  if (!m) return <div className="animate-fade"><TitleSkeleton art="h-60" pull="-mt-24" /></div>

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
    <div className="animate-fade">
      <ShrinkTop head={top} title={m.name} cover={m.poster} onBack={() => nav(-1)}><button aria-label="Assistir" onClick={() => setWatch({ v: series ? nextUp : undefined })} className="press rounded-full bg-accent-500 p-2.5 text-onaccent"><Play size={16} className="fill-current" /></button></ShrinkTop>
      <div ref={top} className="relative">
      <div data-art className="relative h-60 overflow-hidden">
        <ZoomImage src={m.background ?? m.poster} label={`Imagem de fundo de ${m.name}`} />
        <div className="fade-bottom pointer-events-none absolute inset-0" />
        <button aria-label="Voltar" onClick={() => nav(-1)} className="safe-top absolute left-3 top-3 rounded-full bg-black/45 p-2 text-white backdrop-blur"><ArrowLeft size={20} /></button>
      </div>
      <div className="pointer-events-none relative -mt-24 flex gap-4 px-4">
        <div ref={cover} data-flight-target className="pointer-events-auto aspect-[2/3] w-28 shrink-0 self-start overflow-hidden rounded-xl shadow-2xl ring-1 ring-white/10"><ZoomImage src={m.poster} onReady={arrived} label={`Capa de ${m.name}`} /></div>
        <div className="flex min-w-0 flex-col justify-end pb-1">
          {m.logo ? <img src={m.logo} alt={m.name} className="max-h-16 max-w-full self-start object-contain object-left drop-shadow-lg" />
            : <h1 className="line-clamp-3 text-xl font-black leading-tight">{m.name}</h1>}
          <div className="mt-2 flex flex-wrap items-center gap-1.5">
            <Pill tone="accent">{type === 'movie' ? 'Filme' : 'Série'}</Pill>
            {m.releaseInfo && <Pill>{m.releaseInfo}</Pill>}
            {runtime && type === 'movie' && <Pill><Clock size={10} />{runtime >= 60 ? `${Math.floor(runtime / 60)}h ${runtime % 60}min` : `${runtime} min`}</Pill>}
            {m.ageRating && <Pill>{m.ageRating}</Pill>}
            {Number(m.imdbRating) > 0 && <Rating value={Number(m.imdbRating)} size={38} />}
          </div>
        </div>
      </div>
      </div>
      {m.logo && <h1 className="mt-3 px-4 text-lg font-black leading-tight">{m.name}</h1>}
      <div className="px-4">
        <div className="mt-4 flex gap-2">
          <button className={btn + ' relative flex-1 overflow-hidden py-3 text-base'} onClick={() => setWatch({ v: series ? nextUp : undefined })}>
            <Play size={18} className="fill-current" />{resume}
            {pct > 1 && !series && <span className="absolute inset-x-0 bottom-0 h-1 bg-black/25"><span className="block h-full bg-white/80" style={{ width: `${pct}%` }} /></span>}
          </button>
          <button className={btnGhost} aria-label="Minha lista" onClick={() => toggleList({ ref, title: m.name, cover: m.poster, banner: m.background })}>
            <span className={'flex ' + (saved ? 'text-accent-400' : '')}><ListIcon on={saved} /></span>
          </button>
        </div>
        {m.description && <p className="mt-4 line-clamp-6 text-sm leading-relaxed text-fg/85">{m.description}</p>}
        {m.genres?.length ? <p className="mt-2 text-xs text-muted">{m.genres.join(', ')}</p> : null}
      </div>
      {series && (
        <section className="mt-6">
          <h2 className="px-4 text-[17px] font-bold">Episódios</h2>
          {seasons.length > 1 && (
            <div className="no-scrollbar mt-2 flex gap-1.5 overflow-x-auto px-4">
              {seasons.map((s) => <Chip key={s} on={cur === s} onClick={() => setSeason(s)}>{s === 0 ? 'Especiais' : `Temporada ${s}`}</Chip>)}
            </div>
          )}
          <ul className="mt-2 space-y-1 px-2.5">
            {shown.map((v) => {
              const out = released(v)
              const seen = watched.has(order(v))
              const here = progress?.episode === order(v) && !progress.finished
              return (
                <li key={v.id}>
                  <button disabled={!out} onClick={() => setWatch({ v })} className={`press flex w-full items-center gap-3 rounded-2xl p-1.5 text-left active:bg-surface ${out ? '' : 'opacity-50'}`}>
                    <div className="relative aspect-video w-32 shrink-0 overflow-hidden rounded-xl bg-surface2">
                      {v.thumbnail ? <Img src={v.thumbnail} className="h-full w-full" /> : <div className="grid h-full place-items-center text-xl font-black text-muted/50">{v.episode ?? '•'}</div>}
                      {seen && <span className="absolute right-1 top-1 rounded-full bg-black/60 p-0.5"><CheckCircle2 size={14} className="text-emerald-400" /></span>}
                      {here && progress.duration > 0 && <span className="absolute inset-x-0 bottom-0 h-1 bg-white/25"><span className="block h-full bg-accent-500" style={{ width: `${Math.min(100, (progress.position / progress.duration) * 100)}%` }} /></span>}
                    </div>
                    <div className="min-w-0 flex-1">
                      <p className="line-clamp-2 text-[13px] font-semibold">{v.episode != null ? `${v.episode}. ` : ''}{v.title ?? v.name ?? 'Episódio'}</p>
                      {v.released && <p className="text-[11px] text-muted">{out ? '' : 'Estreia em '}{new Date(v.released).toLocaleDateString('pt-BR')}</p>}
                      {v.overview && <p className="mt-0.5 line-clamp-2 text-[11px] text-muted">{v.overview}</p>}
                    </div>
                  </button>
                </li>
              )
            })}
          </ul>
        </section>
      )}
      <Similar type={type} id={id} title={m.name} />
      <p className="px-4 pb-4 pt-8 text-center text-[11px] text-muted">Detalhes: {m.addon}</p>
      {watch && <SourcesSheet key={(watch.v?.id ?? 'm') + (watch.auto ?? '')} ctx={ctxFor(watch.v)} autoAddon={watch.auto} onClose={() => setWatch(undefined)} />}
    </div>
  )
}
