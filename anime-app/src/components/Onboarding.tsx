import { useCallback, useEffect, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { appVersion, isDesktop, isNative, toast } from '../lib/native'
import { itemsOf, notesFor, type Item } from '../lib/news'
import { guideSeen, LAST_SEEN, newsSeen, onAsk, startPlan, STEP, welcomeDone, type Spot } from '../lib/onboarding'
import { load, save } from '../lib/store'
import { opened } from '../../../shared/opening'
import { RestoredNotice } from './Backup'
import { useOpened } from './motion'
import News from './News'
import { Personagem } from './Personagem'
import Tour, { type Step } from './Tour'
import { btn, btnGhost, Sheet } from './ui'
import Welcome from './Welcome'

const STEPS: Step[] = [
  { target: 'carrossel', title: 'Os destaques', text: isDesktop ? 'O que está em alta agora. Eles trocam sozinhos; clique numa miniatura para escolher.' : 'O que está em alta agora. Arraste para os lados e toque na capa para abrir o anime.' },
  { target: 'assistir', title: 'Assistir', text: 'Abre o anime do destaque. Lá você escolhe o episódio e a fonte.' },
  { target: 'buscar', title: 'Buscar', text: isDesktop ? 'Ache um anime pelo nome. Ctrl+K traz você para cá de qualquer tela.' : 'Ache um anime pelo nome ou pelo gênero.' },
  { target: 'lista', title: 'Minha lista', text: 'Tudo que você guardar com o + fica aqui, com o episódio em que parou.' },
  { target: 'addons', title: 'Addons', text: 'São eles que encontram os episódios. Os indicados para anime em português já vêm instalados.' },
  { target: 'mais', title: isDesktop ? 'Ajustes' : 'Mais', text: 'Tema, cor, legendas e o Guia completo, para quando tiver dúvida.' },
]

type Stage = 'restored' | 'welcome' | 'news' | 'invite' | 'tour' | null
/** Quanto as novidades esperam a internet antes de dar a vez ao convite. O que chegar depois fica para a próxima abertura. */
const WAIT = 5000

/** Tudo que aparece por cima do app ao abrir, um de cada vez: dados recuperados, boas-vindas, novidades, convite e guia. */
export default function Onboarding() {
  const [plan] = useState(startPlan)
  const [stage, setStage] = useState<Stage>('restored')
  const [from, setFrom] = useState(plan.tour ?? 0)
  const [spot, setSpot] = useState<Spot>()
  const [news, setNews] = useState<{ from: string; items: Item[]; again?: boolean }>()
  const { pathname } = useLocation()
  const nav = useNavigate()

  const tour = useCallback((step: number) => { setFrom(step); setStage('tour'); nav('/') }, [nav])
  const guide = useCallback(() => {
    if (plan.tour != null) tour(plan.tour)
    else setStage(plan.invite ? 'invite' : null)
  }, [plan, tour])
  const next = useCallback(async () => {
    // as boas-vindas são a própria primeira tela; o resto espera a abertura sair
    if (plan.welcome) return setStage('welcome')
    await opened
    if (!plan.news || !isNative) return guide()
    setStage(null)
    const notes = await Promise.race([notesFor(), new Promise<null>((r) => setTimeout(() => r(null), WAIT))])
    const items = itemsOf(notes ?? '')
    if (!items.length) return guide()
    setNews({ from: load(LAST_SEEN, ''), items }); setStage('news')
  }, [plan, guide])

  useEffect(() => onAsk((a) => {
    if ('tour' in a) tour(0)
    else if ('spot' in a) { nav(a.spot.to); setSpot(a.spot) }
    else notesFor().then((notes) => {
      const items = itemsOf(notes ?? '')
      if (items.length) setNews({ from: '', items, again: true })
      else toast('Não deu para buscar as novidades desta versão. Tente com internet.')
    })
  }), [nav, tour])

  const open = useOpened()
  const finish = () => { guideSeen(); setStage(null) }
  if (!open && !plan.welcome) return null
  if (stage === 'restored') return <RestoredNotice onDone={next} />
  if (stage === 'welcome') return <Welcome onDone={() => { welcomeDone(); save(STEP, 0); tour(0) }} />
  if (stage === 'tour') return pathname === '/' ? <Tour steps={STEPS} start={from} onStep={(i) => save(STEP, i)} onEnd={finish} /> : null
  // as novidades e o convite esperam a pessoa estar no Início, para não cobrir o que ela já abriu
  if (news && (news.again || (stage === 'news' && pathname === '/'))) return (
    <News from={news.from} version={appVersion()} items={news.items} onClose={() => { newsSeen(); setNews(undefined); if (!news.again) guide() }} />
  )
  if (stage === 'invite' && pathname === '/') return (
    <Sheet title="Quer conhecer o app?" onClose={finish}>
      <div className="flex items-center gap-4">
        <Personagem className="w-16 shrink-0" />
        <p className="text-sm text-muted">Em um minuto eu mostro onde fica cada coisa, na própria tela. Dá para pular quando quiser e ver de novo no Guia.</p>
      </div>
      <div className="mt-5 flex gap-2">
        <button className={btnGhost + ' flex-1 py-3'} onClick={finish}>Agora não</button>
        <button className={btn + ' flex-1 py-3'} onClick={() => tour(0)}>Começar</button>
      </div>
    </Sheet>
  )
  if (spot && pathname === spot.to) return <Tour key={spot.target} steps={[spot]} single onEnd={() => setSpot(undefined)} />
  return null
}
