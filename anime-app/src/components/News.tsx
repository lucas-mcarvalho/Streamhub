import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'
import { animate, done, growFrames, reduced, TIME } from '../../../shared/motion'
import type { Item } from '../lib/news'
import { useClock, useOnScreen } from './motion'
import { Personagem } from './Personagem'
import { useTrap } from './trap'
import { btn } from './ui'

/** As duas versões, coluna por coluna: "0.9.0" e "0.10.0" alinham parte com parte. */
export function columns(from: string, to: string): { old: string; now: string }[] {
  const a = from ? from.split('.') : [], b = to.split('.')
  return b.flatMap((part, i) => {
    const old = a[i] ?? '', n = Math.max(part.length, old.length)
    const cells = Array.from({ length: n }, (_, k) => ({ old: old.padStart(n)[k].trim(), now: part.padStart(n)[k].trim() }))
    return i ? [{ old: '.', now: '.' }, ...cells] : cells
  })
}

/** O número da versão vira do antigo para o novo, um dígito de cada vez. */
function Version({ from, to }: { from: string; to: string }) {
  const root = useRef<HTMLSpanElement>(null)
  const cells = columns(from, to)
  useLayoutEffect(() => {
    if (!root.current || reduced()) return
    let k = 0
    const all: Animation[] = []
    Array.from(root.current.children).forEach((el, i) => {
      if (cells[i].old === cells[i].now) return
      const o = { duration: TIME.fly, delay: 240 + k++ * TIME.fly, easing: 'linear' }
      const [now, old] = Array.from(el.children)
      all.push(animate(old, [{ transform: 'rotateX(0deg)', opacity: 1 }, { transform: 'rotateX(-90deg)', opacity: 1, offset: 0.5 }, { transform: 'rotateX(-90deg)', opacity: 0 }], o))
      all.push(animate(now, [{ transform: 'rotateX(90deg)', opacity: 0 }, { transform: 'rotateX(90deg)', opacity: 1, offset: 0.5 }, { transform: 'rotateX(0deg)', opacity: 1 }], o))
    })
    return () => all.forEach((a) => a.cancel())
  }, [from, to]) // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <>
      <span className="sr-only">{to}</span>
      <span ref={root} aria-hidden="true" className="news-version">
        {cells.map((c, i) => <span key={i}><span>{c.now}</span><span className="news-old">{c.old}</span></span>)}
      </span>
    </>
  )
}

/** "O que há de novo": um item em destaque por vez, trocando sozinho ou no toque. Ao fechar, encolhe até Mais (ou Ajustes). */
export default function News({ from, version, items, onClose }: { from: string; version: string; items: Item[]; onClose: () => void }) {
  const [at, setAt] = useState(0)
  const [turns, setTurns] = useState(0)
  const root = useRef<HTMLDivElement>(null)
  const box = useRef<HTMLDivElement>(null)
  const main = useRef<HTMLButtonElement>(null)
  const bar = useRef<HTMLElement>(null)
  const closing = useRef(false)
  const visible = useOnScreen(root)
  useClock(bar, { ms: TIME.news, cycle: `${at}|${turns}`, running: visible && items.length > 1 && !reduced(), onDone: () => setAt((at + 1) % items.length) })
  useEffect(() => { main.current?.focus({ preventScroll: true }) }, [])

  const close = () => {
    if (closing.current) return
    closing.current = true
    const el = box.current!, to = Array.from(document.querySelectorAll('[data-guide=mais]')).find((e) => (e as HTMLElement).offsetWidth > 0)
    root.current!.style.pointerEvents = 'none'
    animate(root.current!.firstElementChild!, [{ opacity: 1 }, { opacity: 0 }], { out: true })
    const frames = to ? growFrames(to.getBoundingClientRect(), el.getBoundingClientRect(), 12, 24).reverse() : [{ opacity: 1 }, { opacity: 0 }]
    // sem esperar para sempre: com a janela escondida a animação não anda
    Promise.race([done(animate(el, frames, { out: true })), new Promise((r) => setTimeout(r, TIME.fly + 200))]).then(onClose)
  }
  useTrap(root, () => { close(); return true })

  return (
    <div ref={root} className="news">
      <div className="news-back animate-fade" onClick={close} />
      <div ref={box} role="dialog" aria-modal="true" aria-labelledby="news-title" className="free news-box">
        <div className="flex items-center gap-4">
          <Personagem className="w-16 shrink-0" />
          <div className="min-w-0">
            <h2 id="news-title" className="text-sm font-bold text-muted">O que há de novo</h2>
            <p className="text-4xl font-black leading-tight"><Version from={from} to={version} /></p>
          </div>
        </div>
        <div className="news-scroll">
          <div className="news-stage">
            {items.map((x, i) => (
              <div key={i} data-on={i === at || undefined} aria-hidden={i !== at}>
                {x.title && <p className="font-bold text-accent-400">{x.title}</p>}
                <p className="text-sm leading-relaxed text-fg/90">{x.text}</p>
              </div>
            ))}
          </div>
          {items.length > 1 && (
            <ul className="mt-3 space-y-1.5">
              {items.map((x, i) => (
                <li key={i} className="cascade" style={{ '--i': i + 3 } as CSSProperties}>
                  <button className="news-item press" aria-current={i === at} onClick={() => { setAt(i); setTurns(turns + 1) }}>
                    <span className="truncate">{x.title ?? x.text}</span>
                    {i === at && <i ref={bar} />}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
        <button ref={main} className={btn + ' mt-4 w-full py-3'} onClick={close}>Continuar</button>
      </div>
    </div>
  )
}
