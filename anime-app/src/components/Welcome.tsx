import { isAndroid, isDesktop } from '../lib/native'
import { useEffect, useRef, useState } from 'react'
import { Check, PlayCircle, Puzzle } from 'lucide-react'
import { ACCENTS, THEMES } from '../lib/theme'
import { useSettings } from '../lib/store'
import { RestoreLink } from './Backup'
import { Personagem } from './Personagem'
import { backStack, btn } from './ui'

/** Boas-vindas da primeira abertura: o que o app faz e a escolha do tema e da cor. */
export default function Welcome({ onDone }: { onDone: () => void }) {
  const [step, setStep] = useState(0)
  const [s, set] = useSettings()
  const steps = [
    <div key={0} className="animate-rise">
      <Personagem className="w-28" />
      <h1 className="mt-6 text-center text-3xl font-black">Animes</h1>
      <p className="mt-3 text-center text-sm text-muted">Seus animes, com legenda em português, direto no {isDesktop ? 'computador' : 'celular'}.</p>
      <ul className="mt-8 space-y-4 text-sm">
        <li className="flex gap-3"><PlayCircle className="shrink-0 text-accent-400" size={20} /><span><b>Catálogo completo</b>: em alta, temporada atual, populares, com episódios e temporadas.</span></li>
        <li className="flex gap-3"><Puzzle className="shrink-0 text-accent-400" size={20} /><span><b>Addons</b> encontram os episódios. Já deixamos instalados os indicados para anime em PT-BR.</span></li>
        <li className="flex gap-3"><Check className="shrink-0 text-accent-400" size={20} /><span><b>Fonte verificada</b>: antes de tocar, o app testa a velocidade e confere se a qualidade é a anunciada.</span></li>
      </ul>
    </div>,
    <div key={1} className="animate-rise">
      <Personagem className="w-28" />
      <h2 className="mt-5 text-center text-2xl font-black">Qual é a sua cor?</h2>
      <p className="mt-2 text-center text-sm text-muted">Dá para mudar depois em {isDesktop ? 'Ajustes' : 'Mais'}.</p>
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
      <Personagem className="w-28" />
      <h2 className="mt-5 text-2xl font-black">Hora da sessão!</h2>
      <p className="mt-3 text-sm text-muted">Escolha um anime, um episódio e a fonte. Agora vou mostrar onde fica cada coisa. O <b className="text-fg">Guia</b> completo está em {isDesktop ? 'Ajustes' : 'Mais'}.</p>
    </div>,
  ]
  const last = step === steps.length - 1
  // voltar (Android, Esc e Alt+←): um passo; no primeiro, segue o normal do aparelho. O foco não sai daqui.
  const root = useRef<HTMLDivElement>(null)
  const main = useRef<HTMLButtonElement>(null)
  const at = useRef(step)
  at.current = step
  useEffect(() => { main.current?.focus({ preventScroll: true }) }, [step])
  useEffect(() => {
    const back = () => { if (at.current > 0) { setStep(at.current - 1); return true } return false }
    const key = (e: KeyboardEvent) => {
      if (e.key.toLowerCase() === 'k' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); e.stopImmediatePropagation() }
      if (e.key !== 'Tab') return
      const all = Array.from(root.current?.querySelectorAll<HTMLElement>('button:not(:disabled)') ?? [])
      const i = all.indexOf(document.activeElement as HTMLElement)
      e.preventDefault()
      all[(i + (e.shiftKey ? -1 : 1) + all.length) % all.length]?.focus()
    }
    backStack.push(back)
    window.addEventListener('keydown', key, true)
    return () => { window.removeEventListener('keydown', key, true); const i = backStack.lastIndexOf(back); if (i >= 0) backStack.splice(i, 1) }
  }, [])
  return (
    <div role="dialog" aria-modal="true" aria-label="Boas-vindas" ref={root} className="free premiere safe-top safe-bottom fixed inset-0 z-[60] flex flex-col bg-canvas px-6 animate-fade">
      <div className="flex justify-end pt-3"><button className="text-sm font-semibold text-muted" onClick={onDone}>Pular</button></div>
      <div className="premiere-content flex flex-1 flex-col justify-center">{steps[step]}</div>
      <div className="flex justify-center gap-1.5 pb-4">{steps.map((_, i) => <span key={i} className={`h-1.5 rounded-full transition-all ${i === step ? 'w-6 bg-accent-500' : 'w-1.5 bg-line'}`} />)}</div>
      {isAndroid && step === 0 && <RestoreLink />}
      <button ref={main} className={btn + ' mb-6 w-full py-3.5 text-base'} onClick={() => (last ? onDone() : setStep(step + 1))}>{last ? 'Começar' : 'Continuar'}</button>
    </div>
  )
}
