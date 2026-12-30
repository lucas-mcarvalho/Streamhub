import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useRef, useState, type MouseEvent, type ReactNode, type RefObject } from 'react'
import { Link } from 'react-router-dom'
import { Play } from 'lucide-react'
import { animate, done, reduced } from '../../../shared/motion'
import { ListIcon } from '../components/motion'
import { Img } from '../components/ui'
import { LIST_KEY, toggleList, useStored, type Saved } from '../lib/store'

/**
 * Prévia das fileiras do computador: com o mouse parado numa capa ela se abre para o lado, com a arte e a sinopse, e as
 * vizinhas dão espaço. Este arquivo é o mesmo nos apps Animes e Filmes e Séries.
 */
export type Peeked = { to: string; state?: unknown; saved: Omit<Saved, 'added'>; meta?: string; text?: string; /** o que faltar é buscado só quando a prévia abre */ load?: () => Promise<{ meta?: string; text?: string; banner?: string }> }

type Open = { card: HTMLElement; p: Peeked; left: number; top: number; width: number; height: number; before: number }
const WIDTH = 430
const Row = createContext<((card: HTMLElement, p: Peeked) => void) | null>(null)

/** Para o cartaz: {@code {...usePeek(dados)}} no link. Fora de uma fileira não faz nada. */
export function usePeek(p: Peeked) {
  const still = useContext(Row)
  return still ? { onMouseMove: (e: MouseEvent<HTMLElement>) => still(e.currentTarget, p) } : {}
}

/** Devolve o que envolve os cartões e a prévia, para ir dentro da fileira (que precisa ser {@code relative}). */
export function usePeekRow(row: RefObject<HTMLDivElement>) {
  const [open, setOpen] = useState<Open | null>(null)
  const timer = useRef<number>()
  const shut = useRef<() => void>()
  const still = useCallback((card: HTMLElement, p: Peeked) => {
    clearTimeout(timer.current)
    timer.current = window.setTimeout(() => {
      const r = row.current, art = card.querySelector<HTMLElement>('.tv-card')
      if (!r || !art || !card.matches(':hover')) return
      // sem espaço à direita, abre para a esquerda
      const spare = r.clientWidth - 32 - (card.offsetLeft - r.scrollLeft)
      const before = Math.max(0, Math.min(WIDTH - art.offsetWidth, WIDTH - spare))
      setOpen({ card, p, left: card.offsetLeft, top: card.offsetTop, width: art.offsetWidth, height: art.offsetHeight, before })
    }, 420)
  }, [row])
  const cancel = useCallback(() => clearTimeout(timer.current), [])
  useEffect(() => {
    const r = row.current
    if (!r) return
    const off = () => { cancel(); shut.current?.() }
    r.addEventListener('mouseleave', off)
    r.addEventListener('scroll', off, { passive: true })
    return () => { cancel(); r.removeEventListener('mouseleave', off); r.removeEventListener('scroll', off) }
  }, [row, cancel])
  const wrap = (children: ReactNode) => (
    <Row.Provider value={still}>
      {children}
      {open && <Panel key={open.p.to} row={row} o={open} shut={shut} onGone={() => setOpen((x) => (x === open ? null : x))} />}
    </Row.Provider>
  )
  return wrap
}

function Panel({ row, o, shut, onGone }: { row: RefObject<HTMLDivElement>; o: Open; shut: { current?: () => void }; onGone: () => void }) {
  const box = useRef<HTMLDivElement>(null)
  const [mylist] = useStored<Saved[]>(LIST_KEY, [])
  const [more, setMore] = useState<{ meta?: string; text?: string; banner?: string }>({})
  const { p } = o
  const { saved } = p
  const listed = mylist.some((x) => x.ref === saved.ref)
  useEffect(() => {
    let alive = true
    p.load?.().then((m) => alive && setMore(m)).catch(() => undefined)
    return () => { alive = false }
  }, [p])

  useLayoutEffect(() => {
    const el = box.current!, r = row.current!
    const closed = `inset(0px ${WIDTH - o.before - o.width}px 0px ${o.before}px round 12px)`, full = 'inset(0px 0px 0px 0px round 12px)'
    const cards = Array.from(r.children).filter((c): c is HTMLElement => c !== el && c !== o.card)
    const at = Array.from(r.children).indexOf(o.card)
    const shove = (on: boolean) => {
      if (reduced()) return
      for (const c of cards) {
        const x = Array.from(r.children).indexOf(c) < at ? -o.before : WIDTH - o.width - o.before
        c.style.transition = 'transform var(--spring-preview-t) var(--spring-preview)'
        c.style.transform = on ? `translateX(${x}px)` : ''
      }
    }
    animate(el, [{ clipPath: closed }, { clipPath: full }], { spring: 'preview' })
    shove(true)
    let gone = false
    const close = () => {
      if (gone) return
      gone = true
      shove(false)
      el.style.pointerEvents = 'none'
      done(animate(el, [{ clipPath: full }, { clipPath: closed }], { spring: 'preview', out: true })).then(onGone)
    }
    shut.current = close
    return () => { if (shut.current === close) shut.current = undefined; shove(false) }
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  const banner = saved.banner ?? more.banner, text = p.text ?? more.text, meta = p.meta ?? more.meta
  return (
    <div ref={box} className="peek" style={{ left: o.left - o.before, top: o.top, width: WIDTH, height: o.height }} onMouseLeave={() => shut.current?.()}>
      {banner && <Img src={banner} className="absolute inset-0 h-full w-full" />}
      <div className="peek-shade absolute inset-0" />
      {/* a capa fica onde estava; os textos abrem do lado que tem espaço */}
      <Link to={p.to} state={p.state} tabIndex={-1} aria-label={saved.title} className="absolute inset-y-0" style={{ left: o.before, width: o.width }}>
        <Img src={saved.cover} className="h-full w-full" />
      </Link>
      <div className="absolute inset-y-0 flex flex-col p-3.5" style={o.before > (WIDTH - o.width) / 2 ? { left: 0, width: o.before } : { left: o.before + o.width, right: 0 }}>
        <p className="line-clamp-2 text-[15px] font-bold leading-tight">{saved.title}</p>
        {meta && <p className="mt-1 truncate text-xs text-muted">{meta}</p>}
        {text && <p className="mt-1.5 line-clamp-4 text-xs leading-[1.15rem] text-fg/85">{text}</p>}
        <div className="mt-auto flex gap-2">
          <Link to={p.to} state={p.state} tabIndex={-1} className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg bg-accent-500 py-2 text-[13px] font-bold text-onaccent hover:brightness-110"><Play size={14} className="fill-current" />Abrir</Link>
          <button tabIndex={-1} aria-label={listed ? 'Tirar da minha lista' : 'Pôr na minha lista'} onClick={() => toggleList(saved)} className="rounded-lg bg-surface2 px-3 hover:bg-fg hover:text-canvas"><ListIcon on={listed} size={16} /></button>
        </div>
      </div>
    </div>
  )
}
