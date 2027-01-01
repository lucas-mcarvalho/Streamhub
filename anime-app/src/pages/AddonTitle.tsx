import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, CheckCircle2, Play } from 'lucide-react'
import { meta, type Meta, type MetaVideo } from '../lib/addons'
import { LIST_KEY, WATCHED_KEY, getSettings, toggleList, useStored, type Saved } from '../lib/store'
import { setPlayerListener } from '../lib/player'
import SourcesSheet, { lastAddon, type WatchCtx } from '../components/Sources'
import { arrived } from '../../../shared/flight'
import { ListIcon, Rating, ShrinkTop, TitleSkeleton, useLanding } from '../components/motion'
import { btn, btnGhost, Chip, Img, Notice, Pill } from '../components/ui'
import { ZoomImage } from '../components/ImageViewer'

/** Título de um catálogo de addon (ex.: AnimesFHD): detalhes e episódios vêm do próprio addon. */
export default function AddonTitle() {
  const { type = 'series', id = '' } = useParams()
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
  const ref = `${type}|${id}`

  useEffect(() => { meta(type, id).then(setM).catch((e) => setError((e as Error).message)) }, [type, id])

  const videos = useMemo(() => (m?.videos ?? []).slice().sort((a, b) => (a.season ?? 0) - (b.season ?? 0) || (a.episode ?? 0) - (b.episode ?? 0)), [m])
  const seasons = [...new Set(videos.map((v) => v.season ?? 0))].sort((a, b) => (a === 0 ? 1 : b === 0 ? -1 : a - b))
  const cur = season ?? seasons.find((s) => s > 0) ?? seasons[0]
  const shown = videos.filter((v) => (v.season ?? 0) === cur)
  const order = (v: MetaVideo) => videos.indexOf(v) + 1

  useEffect(() => {
    setPlayerListener((c, r) => {
      if (r.ref !== ref || r.episode == null) return
      const next = videos[r.episode]   // episode = posição (1…) na lista de vídeos
      if (next && (c.next || (c.ended && getSettings().autoNext))) setWatch({ v: next, auto: lastAddon(ref) ?? undefined })
    })
    return () => setPlayerListener(null)
  }, [ref, videos])

  if (error) return <div className="safe-top p-4 pt-14"><Notice text={`Não deu para abrir: ${error}`} action={<button className={btnGhost} onClick={() => nav(-1)}>Voltar</button>} /></div>
  if (!m) return <div className="animate-fade"><TitleSkeleton art="h-56" pull="-mt-24" /></div>

  const series = videos.length > 0
  const saved = mylist.some((x) => x.ref === ref)
  const watched = new Set(watchedAll[ref] ?? [])
  const ctxFor = (v?: MetaVideo): WatchCtx => {
    const n = v ? order(v) : undefined
    const label = v ? [v.season ? `T${v.season}` : '', v.episode != null ? `E${v.episode}` : '', v.title ?? v.name].filter(Boolean).join(' · ') : 'Filme'
    return {
      ref, title: m.name, cover: m.poster, banner: m.background, label, episode: n, episodeTitle: v?.title ?? v?.name,
      types: [type], ids: [v?.id ?? m.id], hasNext: n != null && n < videos.length,
    }
  }
  return (
    <div className="animate-fade">
      <ShrinkTop head={top} title={m.name} cover={m.poster} onBack={() => nav(-1)}><button aria-label="Assistir" onClick={() => setWatch({ v: series ? videos.find((v) => !watched.has(order(v))) ?? videos[0] : undefined })} className="press rounded-full bg-accent-500 p-2.5 text-onaccent"><Play size={16} className="fill-current" /></button></ShrinkTop>
      <div ref={top} className="relative">
      <div data-art className="relative h-56 overflow-hidden">
        <ZoomImage src={m.background ?? m.poster} label={`Imagem de fundo de ${m.name}`} />
        <div className="fade-bottom pointer-events-none absolute inset-0" />
        <button aria-label="Voltar" onClick={() => nav(-1)} className="press absolute left-3 top-3 rounded-full bg-black/60 p-2.5 text-white"><ArrowLeft size={20} /></button>
      </div>
      <div className="pointer-events-none relative -mt-24 flex gap-4 px-4">
        <div ref={cover} data-flight-target className="pointer-events-auto aspect-[2/3] w-28 shrink-0 self-start overflow-hidden rounded-xl shadow-2xl ring-1 ring-white/10"><ZoomImage src={m.poster} onReady={arrived} label={`Capa de ${m.name}`} /></div>
        <div className="flex min-w-0 flex-col justify-end pb-1">
          <h1 className="line-clamp-3 text-xl font-black leading-tight">{m.name}</h1>
          <div className="mt-2 flex flex-wrap items-center gap-1.5">
            <Pill tone="accent">{m.addon}</Pill>
            {m.releaseInfo && <Pill>{m.releaseInfo}</Pill>}
            {Number(m.imdbRating) > 0 && <Rating value={Number(m.imdbRating)} size={38} />}
          </div>
        </div>
      </div>
      </div>
      <div className="px-4">
        <div className="mt-4 flex gap-2">
          <button className={btn + ' flex-1 py-3 text-base'} onClick={() => setWatch({ v: series ? videos.find((v) => !watched.has(order(v))) ?? videos[0] : undefined })}>
            <Play size={18} className="fill-current" />{series ? 'Assistir' : 'Assistir filme'}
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
            {shown.map((v) => (
              <li key={v.id}>
                <button onClick={() => setWatch({ v })} className="press flex w-full items-center gap-3 rounded-2xl p-1.5 text-left active:bg-surface">
                  <div className="relative aspect-video w-32 shrink-0 overflow-hidden rounded-xl bg-surface2">
                    {v.thumbnail ? <Img src={v.thumbnail} className="h-full w-full" /> : <div className="grid h-full place-items-center text-xl font-black text-muted/50">{v.episode ?? '•'}</div>}
                    {watched.has(order(v)) && <span className="absolute right-1 top-1 rounded-full bg-black/60 p-0.5"><CheckCircle2 size={14} className="text-emerald-400" /></span>}
                  </div>
                  <div className="min-w-0 flex-1">
                    <p className="line-clamp-2 text-[13px] font-semibold">{v.episode != null ? `${v.episode}. ` : ''}{v.title ?? v.name ?? 'Episódio'}</p>
                    {v.released && <p className="text-[11px] text-muted">{new Date(v.released).toLocaleDateString('pt-BR')}</p>}
                  </div>
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}
      {watch && <SourcesSheet key={(watch.v?.id ?? 'm') + (watch.auto ?? '')} ctx={ctxFor(watch.v)} autoAddon={watch.auto} onClose={() => setWatch(undefined)} />}
    </div>
  )
}
