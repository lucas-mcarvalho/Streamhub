import { useEffect, useMemo, useRef, useState, type CSSProperties } from 'react'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { ArrowLeft, CheckCircle2, Clock, Languages, Play } from 'lucide-react'
import { arrived } from '../../../shared/flight'
import {
  details, formatPt, genrePt, isMovie, mapping, relationPt, releasedEpisodes, statusPt, synopsisPt, videoIds,
  type Anime, type EpisodeInfo, type Mapping,
} from '../lib/anilist'
import { HISTORY_KEY, LIST_KEY, POS_KEY, WATCHED_KEY, getSettings, load, toggleList, useStored, type Progress, type Saved } from '../lib/store'
import { setPlayerListener } from '../lib/player'
import SourcesSheet, { lastAddon, type WatchCtx } from '../components/Sources'
import { animePoster, Row, Poster } from '../components/cards'
import { ListIcon, Rating, ShrinkTop, TitleSkeleton, useLanding } from '../components/motion'
import { similar } from '../lib/recs'
import { btn, btnGhost, Chip, Img, Notice, Pill, Spinner } from '../components/ui'
import { ZoomImage } from '../components/ImageViewer'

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
    <li className={order < 12 ? 'cascade' : undefined} style={{ '--i': order } as CSSProperties}>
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
  return <Row title="Animes parecidos">{items.map((x) => animePoster(x))}</Row>
}

export default function AnimePage() {
  const { id } = useParams()
  const anilistId = Number(id)
  const nav = useNavigate()
  const [params, setParams] = useSearchParams()
  // o que a fileira já sabia do anime: o cabeçalho aparece na hora e os detalhes completam depois
  const came = useLocation().state as { preview?: Anime; top?: boolean } | null
  const known = came?.preview?.id === anilistId ? came.preview : undefined
  const [a, setA] = useState(known)
  const top = useRef<HTMLDivElement>(null)
  const head = useRef<HTMLDivElement>(null)
  const cover = useRef<HTMLDivElement>(null)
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

  useLanding(came?.top ? head : cover, a?.id, came?.top)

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
  if (!a) return <div className="animate-fade"><TitleSkeleton art="h-44" pull="-mt-20" /></div>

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

  return (
    <div className="animate-fade">
      <ShrinkTop head={top} title={a.title} cover={a.cover} onBack={() => nav(-1)}>
        {m && (movie || total > 0) && <button aria-label="Assistir" onClick={() => setWatch({ ep: movie ? undefined : nextEp })} className="press rounded-full bg-accent-500 p-2.5 text-onaccent"><Play size={16} className="fill-current" /></button>}
      </ShrinkTop>
      <div ref={top} className="relative">
        <div ref={head} data-art className="relative h-44 overflow-hidden">
          <ZoomImage src={a.banner ?? a.cover} label={`Imagem de fundo de ${a.title}`} />
          <div className="fade-bottom pointer-events-none absolute inset-0" />
        </div>
        <button aria-label="Voltar" onClick={() => nav(-1)} className="press absolute left-3 top-3 rounded-full bg-black/60 p-2.5 text-white"><ArrowLeft size={20} /></button>
        <div className="pointer-events-none relative -mt-20 flex gap-4 px-4">
          <div ref={cover} data-flight-target className="pointer-events-auto aspect-[2/3] w-28 shrink-0 self-start overflow-hidden rounded-xl shadow-2xl ring-1 ring-white/10"><ZoomImage src={a.cover} onReady={arrived} label={`Capa de ${a.title}`} /></div>
          <div className="flex min-w-0 flex-col justify-end pb-1">
            <h1 className="line-clamp-3 text-xl font-black leading-tight">{a.title}</h1>
            {a.romaji && a.romaji !== a.title && <p className="mt-0.5 truncate text-xs text-muted">{a.romaji}</p>}
            <div className="mt-2 flex flex-wrap items-center gap-1.5">
              {a.score && <Rating value={a.score} size={38} />}
              <Pill>{formatPt(a.format)}</Pill>
              {a.year && <Pill>{a.year}</Pill>}
              {a.status && <Pill tone={a.status === 'RELEASING' ? 'good' : 'plain'}>{statusPt(a.status)}</Pill>}
            </div>
          </div>
        </div>
      </div>

      <div className="px-4">
        <p className="mt-3 text-xs text-muted">
          {[a.studio, movie ? a.duration && `${a.duration} min` : total ? `${total} episódios${a.episodes && a.episodes > total ? ` de ${a.episodes}` : ''}` : '', a.genres.slice(0, 4).map(genrePt).join(', ')].filter(Boolean).join(' · ')}
        </p>
        {a.nextAiringAt && (
          <p className="mt-1 flex items-center gap-1 text-xs text-accent-400"><Clock size={12} />Episódio {a.nextEpisode} em {new Date(a.nextAiringAt * 1000).toLocaleString('pt-BR', { weekday: 'long', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' })}</p>
        )}
        <div className="mt-4 flex gap-2">
          <button className={btn + ' flex-1 py-3 text-base'} disabled={!m || (!movie && !total)} onClick={() => setWatch({ ep: movie ? undefined : nextEp })}>
            <Play size={18} className="fill-current" />
            {!m ? 'Carregando…' : movie ? 'Assistir filme' : !total ? 'Ainda não lançado' : last ? `Continuar · Ep. ${nextEp}` : 'Assistir Ep. 1'}
          </button>
          <button className={btnGhost} aria-label="Minha lista" onClick={() => toggleList({ ref, title: a.title, cover: a.cover, banner: a.banner })}>
            <span className={'flex ' + (saved ? 'text-accent-400' : '')}><ListIcon on={saved} /></span>
          </button>
        </div>
        <Synopsis a={a} />
      </div>

      {!movie && total > 0 && (
        <section className="mt-6">
          <div className="flex items-center justify-between px-4">
            <h2 className="text-[17px] font-bold">Episódios</h2>
            <span className="text-xs text-muted">{watched.size > 0 ? `${watched.size} de ${total} vistos` : `${total} episódios`}</span>
          </div>
          {pages > 1 && (
            <div className="no-scrollbar mt-2 flex gap-1.5 overflow-x-auto px-4">
              {Array.from({ length: pages }, (_, i) => <Chip key={i} on={range === i} onClick={() => setRange(i)}>{i * PAGE + 1}–{Math.min(total, (i + 1) * PAGE)}</Chip>)}
            </div>
          )}
          {!m ? <Spinner /> : (
            <ul className="mt-2 space-y-1 px-2.5">
              {Array.from({ length: to - from + 1 }, (_, i) => from + i).map((n, i) => (
                <EpisodeRow key={n} n={n} order={i} info={m.episodes[n]} watched={watched.has(n)} progress={progressOf(n)} onPlay={() => setWatch({ ep: n })} />
              ))}
            </ul>
          )}
        </section>
      )}

      {a.relations && a.relations.length > 0 && (
        <Row title="Temporadas e relacionados">
          {a.relations.map((r) => <Poster key={r.anime.id} to={`/anime/${r.anime.id}`} title={r.anime.title} cover={r.anime.cover} sub={relationPt(r.type)} />)}
        </Row>
      )}
      <Similar id={a.id} />
      <p className="px-4 pt-6 text-center text-[11px] text-muted">Não achou as fontes? <Link to="/guia" className="font-semibold text-accent-400">Veja o guia</Link></p>
      {ctx && <SourcesSheet key={(watch?.ep ?? 0) + (watch?.auto ?? '')} ctx={ctx} autoAddon={watch?.auto} onClose={() => setWatch(undefined)} />}
    </div>
  )
}
