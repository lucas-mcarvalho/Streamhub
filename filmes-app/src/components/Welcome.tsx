import { isAndroid } from '../lib/native'
import { isDesktop } from '../lib/native'
import { useState } from 'react'
import { BookOpen, Check, Palette, PlayCircle, Puzzle } from 'lucide-react'
import { ACCENTS, THEMES } from '../lib/theme'
import { useSettings } from '../lib/store'
import { RestoreLink } from './Backup'
import { btn } from './ui'

/** Boas-vindas da primeira abertura: o que o app faz e a escolha do tema e da cor. */
export default function Welcome({ onDone }: { onDone: () => void }) {
  const [step, setStep] = useState(0)
  const [s, set] = useSettings()
  const steps = [
    <div key={0} className="animate-rise">
      {isAndroid ? <span className="lume lume-wave" aria-hidden="true" /> : <div className="mx-auto grid h-20 w-20 place-items-center rounded-3xl bg-accent-500 text-onaccent shadow-2xl shadow-accent-500/40"><PlayCircle size={42} /></div>}
      <h1 className="mt-6 text-center text-3xl font-black">{isAndroid ? 'Oi, eu sou o Lume!' : 'Filmes e Séries'}</h1>
      <p className="mt-3 text-center text-sm text-muted">Filmes e séries, dublados ou legendados, direto no {isDesktop ? 'computador' : 'celular'}.</p>
      <ul className="mt-8 space-y-4 text-sm">
        <li className="flex gap-3"><PlayCircle className="shrink-0 text-accent-400" size={20} /><span><b>Catálogo em português</b>: em alta, lançamentos, gêneros, temporadas e episódios.</span></li>
        <li className="flex gap-3"><Puzzle className="shrink-0 text-accent-400" size={20} /><span><b>Addons</b> encontram os vídeos. Já vêm instalados o Torrentio (com os sites brasileiros de dublados) e as legendas.</span></li>
        <li className="flex gap-3"><Check className="shrink-0 text-accent-400" size={20} /><span><b>Fonte verificada</b>: antes de tocar, o app testa a velocidade e confere se a qualidade é a anunciada.</span></li>
      </ul>
    </div>,
    <div key={1} className="animate-rise">
      {isAndroid ? <span className="lume lume-point" aria-hidden="true" /> : <div className="mx-auto grid h-16 w-16 place-items-center rounded-2xl bg-accent-500/15 text-accent-400"><Palette size={32} /></div>}
      <h2 className="mt-5 text-center text-2xl font-black">{isAndroid ? 'Qual é a sua cor?' : 'Do seu jeito'}</h2>
      <p className="mt-2 text-center text-sm text-muted">Dá para mudar depois em Mais.</p>
      <div className="mt-6 grid grid-cols-2 gap-2">
        {THEMES.map((t) => (
          <button key={t.id} onClick={() => set({ theme: t.id })} className={`press rounded-xl border-2 px-3 py-2.5 text-sm font-semibold ${s.theme === t.id ? 'border-accent-500 bg-accent-500/10' : 'border-line bg-surface'}`}>{t.name}</button>
        ))}
      </div>
      <div className="mt-6 flex flex-wrap justify-center gap-3">
        {ACCENTS.map((a) => (
          <button key={a.id} aria-label={a.name} onClick={() => set({ accent: a.id })} className="press grid h-11 w-11 place-items-center rounded-full"
            style={{ background: `rgb(${a.rgb.join(' ')})`, boxShadow: s.accent === a.id ? `0 0 0 3px rgb(var(--base)), 0 0 0 5px rgb(${a.rgb.join(' ')})` : undefined }}>
            {s.accent === a.id && <Check size={20} className="text-white drop-shadow" />}
          </button>
        ))}
      </div>
    </div>,
    <div key={2} className="animate-rise text-center">
      {isAndroid ? <span className="lume lume-popcorn" aria-hidden="true" /> : <div className="mx-auto grid h-16 w-16 place-items-center rounded-2xl bg-accent-500/15 text-accent-400"><BookOpen size={32} /></div>}
      <h2 className="mt-5 text-2xl font-black">{isAndroid ? 'Hora da sessão!' : 'Tudo pronto'}</h2>
      <p className="mt-3 text-sm text-muted">Escolha um filme ou série, toque em Assistir e escolha a fonte. Prefere legendado? Troque em Mais → Reprodução. Ficou com dúvida? O <b className="text-fg">Guia</b> (no topo do Início e em Mais) explica cada parte do app.</p>
    </div>,
  ]
  const last = step === steps.length - 1
  return (
    <div className="premiere safe-top safe-bottom fixed inset-0 z-[60] flex flex-col bg-canvas px-6 animate-fade">
      <div className="flex justify-end pt-3"><button className="text-sm font-semibold text-muted" onClick={onDone}>Pular</button></div>
      <div className="premiere-content flex flex-1 flex-col justify-center">{steps[step]}</div>
      <div className="flex justify-center gap-1.5 pb-4">{steps.map((_, i) => <span key={i} className={`h-1.5 rounded-full transition-all ${i === step ? 'w-6 bg-accent-500' : 'w-1.5 bg-line'}`} />)}</div>
      {isAndroid && step === 0 && <RestoreLink />}
      <button className={btn + ' mb-6 w-full py-3.5 text-base'} onClick={() => (last ? onDone() : setStep(step + 1))}>{last ? 'Começar' : 'Continuar'}</button>
    </div>
  )
}
