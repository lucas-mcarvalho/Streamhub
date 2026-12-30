import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { ChevronDown, Compass, MapPin } from 'lucide-react'
import { animate, TIME } from '../../../shared/motion'
import { PageHeader } from '../components/cards'
import { Ring } from '../components/motion'
import { Personagem } from '../components/Personagem'
import { btn, btnGhost, card, Chip } from '../components/ui'
import { ask, READ } from '../lib/onboarding'
import { useStored } from '../lib/store'
import { TABS } from './guideTopics'

/** "#addons" é um assunto do Animes; "#tv/perfis", de outra aba. */
function fromHash(hash: string) {
  const [a, b] = decodeURIComponent(hash.replace('#', '')).split('/')
  const tab = TABS.find((t) => t.id === a && b)
  return { tab: tab?.id ?? TABS[0].id, open: (tab ? b : a) || null }
}

export default function Guide() {
  const { hash } = useLocation()
  const [{ tab, open }, setAt] = useState(() => fromHash(hash))
  const [read, setRead] = useStored<string[]>(READ, [])
  /** o assunto aberto agora: só o anel dele se desenha */
  const [fresh, setFresh] = useState<string>()
  const list = useRef<HTMLUListElement>(null)
  const before = useRef<Map<string, DOMRect>>()
  const { topics } = TABS.find((t) => t.id === tab)!

  const mark = (key: string) => { if (!read.includes(key)) { setFresh(key); setRead([...read, key]) } }
  useEffect(() => {
    if (!hash) return
    const at = fromHash(hash)
    setAt(at)
    if (at.open) { mark(`${at.tab}/${at.open}`); requestAnimationFrame(() => document.getElementById(at.open!)?.scrollIntoView({ block: 'start' })) }
  }, [hash]) // eslint-disable-line react-hooks/exhaustive-deps

  const toggle = (id: string) => {
    before.current = new Map(Array.from(list.current!.children, (e) => [e.id, e.getBoundingClientRect()]))
    if (open !== id) mark(`${tab}/${id}`)
    setAt({ tab, open: open === id ? null : id })
  }
  // o cartão cresce no lugar e os vizinhos deslizam para abrir espaço
  useLayoutEffect(() => {
    const old = before.current
    before.current = undefined
    if (!old || !list.current) return
    for (const el of Array.from(list.current.children)) {
      const was = old.get(el.id), now = el.getBoundingClientRect()
      if (!was) continue
      const moved = Math.abs(was.top - now.top) > 1, grew = now.height - was.height > 1
      if (!moved && !grew) continue
      const radius = getComputedStyle(el).borderRadius
      animate(el, [
        { transform: `translateY(${was.top - now.top}px)`, clipPath: `inset(0px 0px ${grew ? now.height - was.height : 0}px round ${radius})` },
        { transform: 'translateY(0px)', clipPath: `inset(0px 0px 0px round ${radius})` },
      ])
    }
  }, [open])

  const done = topics.filter((t) => read.includes(`${tab}/${t.id}`)).length
  return (
    <div className="animate-fade">
      <PageHeader title="Guia" sub="Como funciona cada parte do StreamHub" />
      <div className="px-4 pt-4">
        <div className={card + ' flex items-center gap-4 p-4'}>
          <Personagem className="w-14 shrink-0" />
          <div className="min-w-0 flex-1">
            <p className="text-sm text-fg/85">Escolha um anime, um episódio e a fonte: o app testa a fonte e toca com legenda em português quando houver.</p>
            <button className={btn + ' mt-3 px-3.5 py-2 text-xs'} onClick={() => ask({ tour: true })}><Compass size={15} />Ver o guia de novo</button>
          </div>
        </div>
        <div role="tablist" aria-label="Partes do projeto" className="no-scrollbar -mx-4 mt-4 flex gap-1.5 overflow-x-auto px-4">
          {TABS.map((t) => <Chip key={t.id} on={t.id === tab} role="tab" onClick={() => { setFresh(undefined); setAt({ tab: t.id, open: null }) }}>{t.name}</Chip>)}
        </div>
        <p className="mt-3 text-xs text-muted" aria-live="polite">{done === topics.length ? 'Você já leu tudo desta aba.' : `${done} de ${topics.length} assuntos lidos`}</p>
        <ul key={tab} ref={list} className="mt-2 space-y-2 pb-6">
          {topics.map((t) => {
            const isOpen = open === t.id, key = `${tab}/${t.id}`, was = read.includes(key)
            return (
              <li key={t.id} id={t.id} className={card + ' scroll-mt-20 overflow-hidden'}>
                <button aria-expanded={isOpen} onClick={() => toggle(t.id)} className="flex w-full items-center gap-3 p-4 text-left">
                  <Ring value={was ? 1 : 0} draw={fresh === key} ms={TIME.ring} size={44} className="text-accent-400">
                    <span className="grid h-8 w-8 place-items-center rounded-full bg-accent-500/15"><t.icon size={17} /></span>
                  </Ring>
                  <div className="min-w-0 flex-1"><p className="font-bold">{t.title}{was && <span className="sr-only"> (lido)</span>}</p><p className="text-xs text-muted">{t.summary}</p></div>
                  <ChevronDown size={18} className={`shrink-0 text-muted transition-transform ${isOpen ? 'rotate-180' : ''}`} />
                </button>
                {isOpen && <div className="border-t border-line/50 px-4 pb-4 pt-1">
                  {t.body}
                  {t.show && <button className={btnGhost + ' mt-4 px-3.5 py-2 text-xs'} onClick={() => ask({ spot: t.show! })}><MapPin size={14} />Mostrar no app</button>}
                </div>}
              </li>
            )
          })}
        </ul>
      </div>
    </div>
  )
}
