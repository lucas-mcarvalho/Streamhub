import { useCallback, useEffect, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { isDesktop } from '../lib/native'
import { guideSeen, onAsk, startPlan, STEP, welcomeDone, type Spot } from '../lib/onboarding'
import { save } from '../lib/store'
import { RestoredNotice } from './Backup'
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

type Stage = 'restored' | 'welcome' | 'invite' | 'tour' | null

/** Tudo que aparece por cima do app ao abrir, um de cada vez: dados recuperados, boas-vindas, convite e guia. */
export default function Onboarding() {
  const [plan] = useState(startPlan)
  const [stage, setStage] = useState<Stage>('restored')
  const [from, setFrom] = useState(plan.tour ?? 0)
  const [spot, setSpot] = useState<Spot>()
  const { pathname } = useLocation()
  const nav = useNavigate()

  const tour = useCallback((step: number) => { setFrom(step); setStage('tour'); nav('/') }, [nav])
  const next = useCallback(() => {
    if (plan.welcome) setStage('welcome')
    else if (plan.tour != null) tour(plan.tour)
    else setStage(plan.invite ? 'invite' : null)
  }, [plan, tour])

  useEffect(() => onAsk((a) => {
    if ('tour' in a) tour(0)
    else if ('spot' in a) { nav(a.spot.to); setSpot(a.spot) }
  }), [nav, tour])

  const finish = () => { guideSeen(); setStage(null) }
  if (stage === 'restored') return <RestoredNotice onDone={next} />
  if (stage === 'welcome') return <Welcome onDone={() => { welcomeDone(); save(STEP, 0); tour(0) }} />
  if (stage === 'tour') return pathname === '/' ? <Tour steps={STEPS} start={from} onStep={(i) => save(STEP, i)} onEnd={finish} /> : null
  // o convite espera a pessoa estar no Início, para não cobrir o que ela já abriu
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
