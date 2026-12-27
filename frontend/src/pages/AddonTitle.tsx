import { useEffect, useMemo, useState } from 'react'
import { useLocation, useParams } from 'react-router-dom'
import { AnimatePresence, motion } from 'framer-motion'
import { Calendar, Clock, Play, Puzzle, Tv, Users } from 'lucide-react'
import { api, type AddonMeta, type AddonVideo } from '../api'
import { Chip, Notice, Score, Spinner } from '../components/ui'
import AddonStreams from '../components/AddonStreams'
import { useAddonStreams } from '../lib/useAddonStreams'
import type { WatchContext } from '../components/StreamCheckModal'
import { useAsync } from '../hooks'

const epName = (v: AddonVideo) => v.title || (v.episode != null ? `Episódio ${v.episode}` : v.id)
const kindOf = (type: string): WatchContext['kind'] => (type === 'movie' ? 'MOVIE' : type === 'anime' ? 'ANIME' : 'SERIES')

/** Título vindo do catálogo de um addon: metadados do addon (Cinemeta etc.), episódios e as fontes de todos os addons. */
export default function AddonTitle() {
  const { type = 'movie', id = '' } = useParams()
  const loc = useLocation()
  const meta = useAsync(() => api<AddonMeta>(`/addons/meta?type=${encodeURIComponent(type)}&id=${encodeURIComponent(id)}`), [type, id])
  const m = meta.data
  const videos = useMemo(() => m?.videos ?? [], [m])
  // filmes (e títulos sem lista de vídeos): o próprio id é o vídeo
  const single = type === 'movie' || videos.length === 0
  const seasons = useMemo(() => [...new Set(videos.map((v) => v.season ?? 0))].sort((a, b) => (a === 0 ? 1 : b === 0 ? -1 : a - b)), [videos])
  const [season, setSeason] = useState<number>()
  useEffect(() => { setSeason(seasons.find((s) => s > 0) ?? seasons[0]) }, [seasons])
  const [video, setVideo] = useState<AddonVideo>()
  useEffect(() => { setVideo(undefined) }, [type, id])

  const videoId = single ? (videos.length === 1 ? videos[0].id : id) : video?.id
  const streams = useAddonStreams()
  const query = (vid: string) => `/addons/streams?type=${encodeURIComponent(type)}&id=${encodeURIComponent(vid)}`
  const load = () => { if (videoId) streams.load(query(videoId)) }
  useEffect(() => { if (videoId && m && !streams.addons.loading) load() }, [videoId, m, streams.addons.loading]) // eslint-disable-line react-hooks/exhaustive-deps
  // pré-carrega o episódio seguinte da lista (o servidor guarda as fontes por alguns minutos)
  useEffect(() => {
    if (single || !video || !streams.result || streams.pending.length > 0) return
    const i = videos.findIndex((v) => v.id === video.id)
    const next = i >= 0 ? videos[i + 1] : undefined
    if (next) streams.prefetch(query(next.id))
  }, [streams.result, streams.pending.length]) // eslint-disable-line react-hooks/exhaustive-deps

  if (meta.loading) return <Spinner />
  if (meta.error || !m) return <Notice text={meta.error ?? 'Título não encontrado nos addons'} />
  const sub = !single && video ? `${video.season ? `T${video.season} · ` : ''}${video.episode != null ? `Episódio ${video.episode}` : ''}${video.title ? ` — ${video.title}` : ''}` : undefined
  const runtime = parseInt(m.runtime ?? '', 10)
  const ctx: WatchContext = {
    videoType: type, videoId, title: m.name, subtitle: sub, poster: m.poster, back: loc.pathname,
    kind: kindOf(type), catalogRef: `addon:${type}:${id}`, season: video?.season ?? null, episode: video?.episode ?? null,
    runtimeMin: Number.isFinite(runtime) ? runtime : null,
    titles: [m.name], year: Number.isFinite(parseInt(m.releaseInfo ?? '', 10)) ? parseInt(m.releaseInfo ?? '', 10) : null,
    captions: videoId && /^tt\d+/.test(videoId) ? { imdb: videoId, movie: type === 'movie' } : undefined,
  }
  const shown = videos.filter((v) => (v.season ?? 0) === season)
  return (
    <div>
      <div className="relative -mx-4 -mt-6 h-72 overflow-hidden md:h-96">
        {m.background && <motion.img src={m.background} alt="" className="absolute inset-0 h-full w-full scale-110 object-cover opacity-60" initial={{ opacity: 0 }} animate={{ opacity: 0.6 }} />}
        <div className="absolute inset-0 bg-gradient-to-t from-canvas via-canvas/60 to-transparent" />
      </div>
      <div className="relative -mt-40 flex flex-col gap-8 md:flex-row">
        <motion.div initial={{ opacity: 0, y: 40 }} animate={{ opacity: 1, y: 0 }} className="mx-auto w-52 shrink-0 md:mx-0 md:w-64">
          {m.poster ? <img src={m.poster} alt={m.name} className="w-full rounded-xl shadow-2xl shadow-black/70 ring-1 ring-white/10" /> : <div className="aspect-[2/3] rounded-xl bg-surface2" />}
        </motion.div>
        <div className="flex-1">
          {m.logo ? <img src={m.logo} alt={m.name} className="max-h-28 max-w-sm object-contain" /> : <h1 className="font-display text-4xl font-bold leading-tight tracking-wide md:text-6xl">{m.name}</h1>}
          <div className="mt-4 flex flex-wrap items-center gap-2 text-sm text-zinc-300">
            {m.rating ? <Score value={m.rating} big /> : null}
            {m.releaseInfo && <span className="inline-flex items-center gap-1"><Calendar size={14} />{m.releaseInfo}</span>}
            {m.runtime && <span className="inline-flex items-center gap-1"><Clock size={14} />{m.runtime}</span>}
            <span className="inline-flex items-center gap-1 text-xs text-zinc-500"><Puzzle size={13} />dados de {m.addonName}</span>
          </div>
          <div className="mt-3 flex flex-wrap gap-2">{m.genres.map((g) => <Chip key={g}>{g}</Chip>)}</div>
          {m.description && <p className="glass mt-5 rounded-2xl p-5 text-sm leading-relaxed text-zinc-200">{m.description}</p>}
          {(m.director.length > 0 || m.cast.length > 0) && (
            <p className="mt-3 flex flex-wrap gap-x-4 text-xs text-zinc-400">
              {m.director.length > 0 && <span><b className="text-zinc-300">Direção:</b> {m.director.slice(0, 3).join(', ')}</span>}
              {m.cast.length > 0 && <span className="inline-flex items-center gap-1"><Users size={12} />{m.cast.slice(0, 6).join(', ')}</span>}
            </p>
          )}
          {single && <a href="#fontes" className="mt-6 inline-flex items-center gap-2.5 rounded-xl bg-accent-600 px-6 py-3 text-base font-bold text-white shadow-xl shadow-accent-600/30 transition hover:bg-accent-500"><Play size={20} />Assistir</a>}
        </div>
      </div>

      {!single && (
        <section className="mt-10">
          <h2 className="mb-4 flex items-center gap-2 font-display text-2xl font-semibold tracking-wide"><Tv size={20} className="text-accent-400" />Episódios</h2>
          <div className="no-scrollbar mb-4 flex gap-1.5 overflow-x-auto">
            {seasons.map((s) => (
              <button key={s} onClick={() => setSeason(s)}
                className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${season === s ? 'bg-accent-600 text-white' : 'bg-surface2/70 text-zinc-300 hover:bg-surface2'}`}>
                {s === 0 ? 'Especiais' : `Temporada ${s}`}
              </button>
            ))}
          </div>
          <AnimatePresence mode="wait">
            <motion.ul key={season} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} className="grid gap-2 md:grid-cols-2">
              {shown.map((v) => {
                const on = video?.id === v.id
                return (
                  <li key={v.id}>
                    <button onClick={() => { setVideo(v); setTimeout(() => document.getElementById('fontes')?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 50) }}
                      className={`glass flex w-full gap-3 rounded-xl p-3 text-left transition hover:ring-1 hover:ring-accent-500/60 ${on ? 'ring-2 ring-accent-500' : ''}`}>
                      {v.thumbnail ? <img src={v.thumbnail} alt="" loading="lazy" className="h-16 w-28 shrink-0 rounded-lg object-cover" /> : <span className="grid h-16 w-28 shrink-0 place-items-center rounded-lg bg-surface2"><Play size={18} /></span>}
                      <span className="min-w-0 text-sm"><b className="text-accent-400">{v.episode ?? ''}.</b> {epName(v)}
                        {v.released && <span className="ml-1 text-xs text-zinc-500">{v.released.slice(0, 10)}</span>}
                        <span className="line-clamp-2 block text-xs text-zinc-400">{v.overview}</span></span>
                    </button>
                  </li>
                )
              })}
            </motion.ul>
          </AnimatePresence>
        </section>
      )}

      <section id="fontes" className="mt-10 scroll-mt-28">
        <h2 className="mb-1 flex items-center gap-2 font-display text-2xl font-semibold tracking-wide"><Puzzle size={20} className="text-accent-400" />Fontes{sub ? <span className="text-base font-normal text-zinc-400">· {sub}</span> : null}</h2>
        <p className="mb-4 text-xs text-zinc-500">Antes de tocar, o StreamHub testa se a fonte está estável e mostra a qualidade real do vídeo.</p>
        <div className="glass rounded-2xl p-4">
          {videoId ? <AddonStreams key={videoId} result={streams.result} pending={streams.pending} error={streams.error} ctx={ctx} onReload={load} />
            : <p className="text-sm text-zinc-500">Escolha um episódio acima para ver as fontes.</p>}
        </div>
      </section>
    </div>
  )
}
