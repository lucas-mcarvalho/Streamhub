import { useEffect, useMemo, useRef, useState, type CSSProperties } from 'react'
import { useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { arrived } from '../../../shared/flight'
import { CheckCircle2, Clock, Languages, Play } from 'lucide-react'
import {
  details, formatPt, genrePt, isMovie, mapping, relationPt, releasedEpisodes, statusPt, synopsisPt, videoIds,
  type Anime, type EpisodeInfo, type Mapping,
} from '../lib/anilist'
import { HISTORY_KEY, LIST_KEY, POS_KEY, WATCHED_KEY, getSettings, load, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { setPlayerListener } from '../lib/player'
import SourcesSheet, { lastAddon, type WatchCtx } from '../components/Sources'
import { ListIcon, Rating, ShrinkTop, TitleSkeleton, useLanding } from '../components/motion'
import { HeroStage } from './Hero'
import { animeCard, Card, primary, secondary, Strip } from './parts'
import { similar } from '../lib/recs'
import { btnGhost, Chip, Img, Notice, Pill, Spinner } from '../components/ui'

const PAGE = 50

function Synopsis({ a }: { a: Anime }) {
  const [pt, setPt] = useState<string>()
  const [mode, setMode] = useState<'pt' | 'en'>(getSettings().translate ? 'pt' : 'en')
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState(false)
  const [open, setOpen] = useState(false)
  useEffect(() => {
    if (mode !== 'pt' || pt || !a.description) return
    setBusy(true)
    synopsisPt(a).then((t) => { setPt(t); setFailed(false) }).catch(() => { setMode('en'); setFailed(true) }).finally(() => setBusy(false))
  }, [mode, a.id]) // eslint-disable-line react-hooks/exhaustive-deps
  if (!a.description) return null
  const text = mode === 'pt' && pt ? pt : a.description
  return (
    <div className="mt-4">
      <p className={`whitespace-pre-line text-sm leading-relaxed text-fg/85 ${open ? '' : 'line-clamp-3'}`} onClick={() => setOpen(!open)}>{busy ? 'Traduzindo…' : text}</p>
      <div className="mt-1 flex gap-4 text-xs font-semibold">
        <button className="text-accent-400" onClick={() => setOpen(!open)}>{open ? 'Mostrar menos' : 'Ler mais'}</button>
        <button className="flex items-center gap-1 text-muted" onClick={() => setMode(mode === 'pt' ? 'en' : 'pt')}><Languages size={13} />{mode === 'pt' ? 'Ver original' : 'Traduzir'}</button>
        {failed && !busy && mode === 'en' && <span className="font-normal text-muted">Tradução indisponível agora. Tente de novo mais tarde.</span>}
      </div>
    </div>
  )
}

function EpisodeRow({ n, order, info, watched, progress, onPlay }: { n: number; order: number; info?: EpisodeInfo; watched: boolean; progress?: number; onPlay: () => void }) {
  return (
    <li className={order < 16 ? 'cascade' : undefined} style={{ '--i': order } as CSSProperties}>
      <button onClick={onPlay} className="press flex w-full gap-3 rounded-2xl p-1.5 text-left active:bg-surface">
        <div className="relative aspect-video w-36 shrink-0 overflow-hidden rounded-xl bg-surface2">
          {info?.image ? <Img src={info.image} className="h-full w-full" /> : <div className="grid h-full place-items-center text-2xl font-black text-muted/50">{n}</div>}
          <div className="absolute inset-0 grid place-items-center bg-black/20"><Play size={22} className="fill-white text-white drop-shadow" /></div>
          {progress != null && progress > 0 && <div className="absolute inset-x-0 bottom-0 h-1 bg-white/30"><div className="h-full bg-accent-500" style={{ width: `${progress}%` }} /></div>}
          {watched && <span className="absolute right-1 top-1 rounded-full bg-black/60 p-0.5"><CheckCircle2 size={14} className="text-emerald-400" /></span>}
        </div>
        <div className="min-w-0 flex-1 py-0.5">
          <p className={`line-clamp-2 text-[13px] font-semibold leading-snug ${watched ? 'text-muted' : ''}`}>{n}. {info?.title ?? `Episódio ${n}`}</p>
          <p className="mt-0.5 text-[11px] text-muted">{[info?.airDate && new Date(info.airDate + 'T12:00').toLocaleDateString('pt-BR'), info?.runtime && info.runtime + ' min'].filter(Boolean).join(' · ')}</p>
          {info?.overview && <p className="mt-0.5 line-clamp-2 text-[11px] text-muted">{info.overview}</p>}
        </div>
      </button>
    </li>
  )
}

/** "Animes parecidos": as recomendações da comunidade da AniList para este título. */
function Similar({ id }: { id: number }) {
  const [items, setItems] = useState<Anime[]>()
  useEffect(() => { setItems(undefined); similar(id).then(setItems).catch(() => setItems([])) }, [id])
  if (!items?.length) return null
  return <Strip title="Animes parecidos">{items.map(animeCard)}</Strip>
}

// Mesma lógica de pages/Anime.tsx (celular), com o desenho de computador.
export default function AnimePage() {
  const { id } = useParams()
  const anilistId = Number(id)
  const nav = useNavigate()
  const [params, setParams] = useSearchParams()
  // vindo de uma capa ou do destaque: o que já se sabia do anime aparece na hora
  const came = useLocation().state as { preview?: Anime; hero?: boolean; scroll?: number } | null
  const known = came?.preview?.id === anilistId ? came.preview : undefined
  const [a, setA] = useState(known)
  const cover = useRef<HTMLDivElement>(null)
  const top = useRef<HTMLDivElement>(null)
  const [m, setM] = useState<Mapping>()
  const [error, setError] = useState<string>()
  const [range, setRange] = useState(0)
  const [watch, setWatch] = useState<{ ep?: number; auto?: string }>()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [watchedAll] = useStored<Record<string, number[]>>(WATCHED_KEY, {})
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const ref = 'anilist:' + anilistId

  useEffect(() => {
    setA(known); setM(undefined); setError(undefined); setWatch(undefined)
    details(anilistId).then(setA).catch((e) => setError((e as Error).message))
    mapping(anilistId).then(setM)
  }, [anilistId])

  useLanding(cover, !!a)

  const total = useMemo(() => {
    if (!a) return 0
    if (isMovie(a)) return 0
    const released = releasedEpisodes(a)
    const known = m ? Math.max(0, ...Object.keys(m.episodes).map(Number)) : 0
    return released || known || a.episodes || 0
  }, [a, m])

  const watched = new Set(watchedAll[ref] ?? [])
  const last = history[ref]
  // próximo a ver: continua o que parou, ou o seguinte ao último visto
  const nextEp = !last || last.episode == null ? 1 : last.finished ? Math.min(total || last.episode + 1, last.episode + 1) : last.episode

  // ?ep=N (vindo de "Continuar assistindo"): abre direto as fontes desse episódio
  useEffect(() => {
    const ep = Number(params.get('ep'))
    if (!a || !m || !ep) return
    setRange(Math.floor((ep - 1) / PAGE))
    setWatch({ ep })
    setParams({}, { replace: true })
  }, [a, m]) // eslint-disable-line react-hooks/exhaustive-deps

  // ao fechar o player: "Próximo episódio" (ou fim com a reprodução automática) abre o seguinte com o mesmo addon
  useEffect(() => {
    setPlayerListener((c, r) => {
      if (r.ref !== ref || r.episode == null) return
      const autoNext = c.next || (c.ended && getSettings().autoNext)
      if (autoNext && r.episode < total) {
        setRange(Math.floor(r.episode / PAGE))
        setWatch({ ep: r.episode + 1, auto: lastAddon(ref) ?? undefined })
      }
    })
    return () => setPlayerListener(null)
  }, [ref, total])

  if (error) return <div className="safe-top p-4 pt-14"><Notice text={`Não deu para abrir este anime: ${error}`} action={<button className={btnGhost} onClick={() => nav(-1)}>Voltar</button>} /></div>
  if (!a) return <div className="pb-16"><TitleSkeleton art="h-[240px]" pull="-mt-24" wide /></div>

  const saved = mylist.some((x) => x.ref === ref)
  const movie = isMovie(a)
  const ctxFor = (ep?: number): WatchCtx | null => {
    if (!m) return null
    const info = ep != null ? m.episodes[ep] : undefined
    return {
      ref, title: a.title, cover: a.cover, banner: a.banner ?? info?.image,
      label: ep != null ? `Episódio ${ep}${info?.title ? ' · ' + info.title : ''}` : 'Filme',
      episode: ep, episodeTitle: info?.title, types: movie ? ['movie', 'anime'] : ['series', 'anime'],
      ids: videoIds(a, m, ep), titles: [a.romaji ?? '', a.title], year: a.year,
      season: info?.season, seasonEpisode: info?.episode, absolute: info?.absolute, runtimeMin: info?.runtime ?? a.duration, mal: a.idMal ?? m.mal, hasNext: ep != null && ep < total,
    }
  }
  const ctx = watch ? ctxFor(watch.ep) : null
  const pages = Math.ceil(total / PAGE)
  const from = range * PAGE + 1
  const to = Math.min(total, from + PAGE - 1)
  const progressOf = (n: number) => {
    const pos = load<number>(POS_KEY(ref, n), 0)
    const dur = last?.episode === n ? last.duration : 0
    return pos && dur ? Math.min(100, (pos / dur) * 100) : undefined
  }

  const actions = (
    <>
      <button className={primary} disabled={!m || (!movie && !total)} onClick={() => setWatch({ ep: movie ? undefined : nextEp })}>
        <Play size={17} className="fill-current" />
        {!m ? 'Carregando…' : movie ? 'Assistir filme' : !total ? 'Ainda não lançado' : last ? `Continuar · Ep. ${nextEp}` : 'Assistir Ep. 1'}
      </button>
      <button className={secondary} onClick={() => toggleList({ ref, title: a.title, cover: a.cover, banner: a.banner })}>
        <ListIcon on={saved} size={17} />{saved ? 'Na minha lista' : 'Minha lista'}
      </button>
    </>
  )
  const airing = a.nextAiringAt && (
    <p className="mt-2 flex items-center gap-1 text-xs text-accent-400"><Clock size={12} />Episódio {a.nextEpisode} em {new Date(a.nextAiringAt * 1000).toLocaleString('pt-BR', { weekday: 'long', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' })}</p>
  )

  return (
    <div className="pb-16">
      {came?.hero && known ? (
        <>
          <HeroStage a={a} scroll={came.scroll}>{actions}</HeroStage>
          <div className="cascade max-w-3xl px-8">{airing}<Synopsis a={a} /></div>
        </>
      ) : <>
      <ShrinkTop head={top} title={a.title} cover={a.cover} />
      <div ref={top} className="relative">
      <div data-art className="relative h-[240px] overflow-hidden">
        <Img src={a.banner ?? a.cover} className="h-full w-full" />
        <div className="absolute inset-0 bg-gradient-to-t from-canvas via-canvas/40 to-transparent" />
      </div>
      <div className="relative -mt-24 flex gap-7 px-8">
        <div ref={cover} data-flight-target className="aspect-[2/3] w-[180px] shrink-0 self-start overflow-hidden rounded-xl bg-surface2 shadow-2xl"><Img src={a.cover} onReady={arrived} className="h-full w-full" /></div>
        <div className="min-w-0 max-w-2xl flex-1 pt-6">
          <h1 className="display text-5xl">{a.title}</h1>
          <p className="mt-1 text-sm text-muted">{[a.romaji !== a.title && a.romaji, a.year, movie ? a.duration && `${a.duration} min` : total ? `${total} episódios` : '', a.studio].filter(Boolean).join('  ·  ')}</p>
          <div className="mt-3 flex flex-wrap items-center gap-1.5">
            {a.score && <Rating value={a.score} />}
            <Pill>{formatPt(a.format)}</Pill>
            {a.status && <Pill tone={a.status === 'RELEASING' ? 'good' : 'plain'}>{statusPt(a.status)}</Pill>}
            {a.genres.slice(0, 4).map((g) => <Pill key={g}>{genrePt(g)}</Pill>)}
          </div>
          {airing}
          <Synopsis a={a} />
          <div className="mt-5 flex gap-3">{actions}</div>
        </div>
      </div>
      </div>
      </>}

      {!movie && total > 0 && (
        <section className="mt-9 px-8">
          <div className="mb-3 flex flex-wrap items-center gap-3">
            <h2 className="display mr-2 text-2xl">Episódios</h2>
            {pages > 1 && Array.from({ length: pages }, (_, i) => <Chip key={i} on={range === i} onClick={() => setRange(i)}>{i * PAGE + 1}–{Math.min(total, (i + 1) * PAGE)}</Chip>)}
            <span className="ml-auto text-xs text-muted">{watched.size > 0 ? `${watched.size} de ${total} vistos` : `${total} episódios`}</span>
          </div>
          {!m ? <Spinner /> : (
            <ul className="grid gap-1 xl:grid-cols-2">
              {Array.from({ length: to - from + 1 }, (_, i) => from + i).map((n, i) => (
                <EpisodeRow key={n} n={n} order={i} info={m.episodes[n]} watched={watched.has(n)} progress={progressOf(n)} onPlay={() => setWatch({ ep: n })} />
              ))}
            </ul>
          )}
        </section>
      )}

      <div className="mt-9">
        {a.relations && a.relations.length > 0 && (
          <Strip title="Temporadas e relacionados">{a.relations.map((r) => <Card key={r.anime.id} to={`/anime/${r.anime.id}`} title={r.anime.title} cover={r.anime.cover} sub={relationPt(r.type)} />)}</Strip>
        )}
        <Similar id={a.id} />
      </div>
      {ctx && <SourcesSheet key={(watch?.ep ?? 0) + (watch?.auto ?? '')} ctx={ctx} autoAddon={watch?.auto} onClose={() => setWatch(undefined)} />}
    </div>
  )
}
