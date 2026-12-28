import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Check, Pause, Play, Plus } from 'lucide-react'
import { genrePt, type Anime } from '../lib/anilist'
import { LIST_KEY, toggleList, useStored, type Saved } from '../lib/store'
import { btn, btnGhost, Img, Score } from './ui'

const SHOWN = 7
const EVERY = 7000

/** Distância de um cartão até o do meio, dando a volta na lista (o último fica à esquerda do primeiro). */
export function offsetOf(index: number, position: number, count: number) {
  const d = (((index - position) % count) + count) % count
  return d > count / 2 ? d - count : d
}

/**
 * Destaques do Início. Usa a capa vertical, sempre inteira: o banner da AniList é uma faixa de 1900×400 e, numa tela em
 * pé, só um pedaço do meio aparecia. As capas acompanham o dedo e trocam sozinhas a cada 7 segundos.
 */
export default function Carousel({ items }: { items: Anime[] }) {
  const nav = useNavigate()
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [position, setPosition] = useState(0)   // sem limite: o resto da divisão diz qual é o cartão
  const [drag, setDrag] = useState<number | null>(null)
  const [paused, setPaused] = useState(() => window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  const touch = useRef<{ x: number; y: number; at: number; step: number; moving: boolean } | null>(null)
  const swiped = useRef(false)
  const shown = items.filter((a) => a.cover).slice(0, SHOWN)
  const n = shown.length
  const dragging = drag != null

  useEffect(() => {
    if (n < 2 || paused || dragging) return
    const t = setTimeout(() => setPosition((p) => p + 1), EVERY)
    return () => clearTimeout(t)
  }, [n, paused, dragging, position])

  if (!n) {
    return (
      <div className="showcase safe-top">
        <div className="showcase-stage"><div className="showcase-card shimmer" /></div>
        <div className="h-[11.5rem]" />
      </div>
    )
  }

  const current = ((position % n) + n) % n
  const a = shown[current]
  const saved = mylist.some((x) => x.ref === 'anilist:' + a.id)
  const at = position - (drag ?? 0)
  const goTo = (j: number) => setPosition((p) => p + offsetOf(j, p, n))

  const down = (e: React.PointerEvent<HTMLDivElement>) => {
    swiped.current = false
    if (n < 2 || !e.isPrimary) return
    const card = e.currentTarget.querySelector<HTMLElement>('.showcase-card')
    touch.current = { x: e.clientX, y: e.clientY, at: e.timeStamp, step: (card?.offsetWidth ?? 220) * 0.75, moving: false }
  }
  const move = (e: React.PointerEvent<HTMLDivElement>) => {
    const t = touch.current
    if (!t || !e.isPrimary) return
    const dx = e.clientX - t.x
    if (!t.moving) {
      if (Math.abs(dx) < 8 || Math.abs(dx) < Math.abs(e.clientY - t.y)) return
      t.moving = true
      swiped.current = true
      e.currentTarget.setPointerCapture(e.pointerId)
    }
    setDrag(Math.max(-1, Math.min(1, dx / t.step)))
  }
  const up = (e: React.PointerEvent<HTMLDivElement>) => {
    const t = touch.current
    touch.current = null
    if (!t?.moving) return
    const dx = e.clientX - t.x
    const fast = Math.abs(dx) / Math.max(1, e.timeStamp - t.at) > 0.35
    setDrag(null)
    if (e.type === 'pointerup' && (fast || Math.abs(dx) > t.step * 0.4)) setPosition((p) => p + (dx < 0 ? 1 : -1))
  }

  return (
    <div className="showcase safe-top" data-dragging={dragging || undefined}>
      <div className="showcase-backdrop" aria-hidden="true">
        {shown.map((x, j) => {
          const d = Math.abs(offsetOf(j, at, n))
          return d < 2 && <img key={x.id} src={x.cover} alt="" decoding="async" style={{ opacity: Math.max(0, 1 - d) }} />
        })}
      </div>
      <div className="showcase-stage" onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}
        onClickCapture={(e) => { if (swiped.current) { e.preventDefault(); e.stopPropagation(); swiped.current = false } }}>
        {shown.map((x, j) => {
          const d = offsetOf(j, at, n)
          const far = Math.abs(d)
          const center = j === current
          return (
            <button key={x.id} type="button" className="showcase-card" tabIndex={center ? 0 : -1} aria-hidden={!center}
              aria-label={center ? `Abrir ${x.title}` : undefined} onClick={() => (center ? nav(`/anime/${x.id}`) : goTo(j))}
              style={{
                transform: `translate(-50%, 0) translateX(${d * 48}%) scale(${Math.max(0.6, 1 - far * 0.2)})`,
                opacity: Math.max(0, Math.min(1, 2 - far)), filter: `brightness(${1 - Math.min(1, far) * 0.5})`, zIndex: 10 - Math.round(far * 2), pointerEvents: far > 1.5 ? 'none' : undefined,
              }}>
              <Img src={x.cover} className="h-full w-full" />
              {center && <span className="absolute left-2 top-2"><Score value={x.score} /></span>}
            </button>
          )
        })}
      </div>
      <div className="relative px-4 text-center">
        <div key={a.id} className="animate-rise">
          <h1 className="showcase-title"><span className="line-clamp-2">{a.title}</span></h1>
          <p className="truncate text-xs text-muted">{['Em alta', a.year, ...a.genres.slice(0, 2).map(genrePt)].filter(Boolean).join(' · ')}</p>
        </div>
        <div className="mx-auto mt-3 flex max-w-md gap-2">
          <Link to={`/anime/${a.id}`} className={btn + ' min-h-[2.75rem] flex-1'}><Play size={17} className="fill-current" />Assistir</Link>
          <button aria-pressed={saved} className={btnGhost + ' min-h-[2.75rem]'} onClick={() => toggleList({ ref: 'anilist:' + a.id, title: a.title, cover: a.cover, banner: a.banner })}>
            {saved ? <Check size={17} className="text-accent-400" /> : <Plus size={17} />}Minha lista
          </button>
        </div>
        {n > 1 && (
          <div className="showcase-dots">
            {shown.map((x, j) => <button key={x.id} type="button" aria-label={x.title} aria-current={j === current} onClick={() => goTo(j)} />)}
            <button type="button" className="showcase-pause" onClick={() => setPaused(!paused)} aria-label={paused ? 'Reproduzir destaques' : 'Pausar destaques'}>
              {paused ? <Play size={15} /> : <Pause size={15} />}
            </button>
          </div>
        )}
      </div>
    </div>
  )
}
