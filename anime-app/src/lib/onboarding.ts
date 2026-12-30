import { appVersion } from './native'
import { load, save } from './store'

/**
 * O que mostrar ao abrir o app: boas-vindas, novidades da versão, convite ou guia. Uma coisa de cada vez, nesta ordem.
 * Quem termina, pula ou recusa o guia não o recebe de novo sozinho; quem fecha o app no meio continua do passo em que parou.
 */

export const WELCOMED = 'anime.welcomed'
/** Vai no backup: quem troca de celular não vê o guia outra vez. */
export const SEEN = 'anime.guide.seen'
/** Passo em que o guia parou. É só deste aparelho. */
export const STEP = 'anime.guide.step'
/** Assuntos já lidos na página Guia. */
export const READ = 'anime.guide.read'
export const LAST_SEEN = 'anime.update.lastSeen'

export type Saved = { welcomed: boolean; /** outros dados do app, além dos que ele mesmo cria aqui */ hasData: boolean; lastSeen?: string; seen: boolean; step?: number }
export type Plan = { welcome: boolean; news: boolean; invite: boolean; /** passo de onde o guia continua */ tour?: number }

/** A regra, sem tocar em nada. */
export function planFor(s: Saved, version: string): Plan {
  // instalação nova: nada guardado, ou só o que a primeira abertura (interrompida) deixou
  const welcome = !s.welcomed && !(s.hasData && !s.lastSeen)
  if (welcome) return { welcome, news: false, invite: false }
  const tour = !s.seen && s.step != null ? s.step : undefined
  return { welcome, news: s.lastSeen !== version, invite: !s.seen && tour == null, tour }
}

const OWN = [WELCOMED, SEEN, STEP, READ, LAST_SEEN, 'anime.update.notes']

export function readSaved(): Saved {
  const keys = Array.from({ length: localStorage.length }, (_, i) => localStorage.key(i)!)
  return {
    welcomed: !!localStorage.getItem(WELCOMED),
    hasData: keys.some((k) => (/^(anime\.|pos:)/.test(k) || k === 'sourceMarks') && !OWN.includes(k)),
    lastSeen: load<string | undefined>(LAST_SEEN, undefined),
    seen: !!localStorage.getItem(SEEN),
    step: load<number | undefined>(STEP, undefined),
  }
}

let plan: Plan | undefined
/** Lê os dados e decide. Precisa rodar antes de o app instalar os addons padrão, que já contam como dados. */
export function startPlan(): Plan {
  if (plan) return plan
  plan = decide()
  return plan
}

export function decide(version = appVersion()): Plan {
  const p = planFor(readSaved(), version)
  if (p.welcome) save(LAST_SEEN, version)
  // o app do computador não tinha boas-vindas: quem já o usava não passa por elas agora
  else localStorage.setItem(WELCOMED, '1')
  return p
}

export const welcomeDone = () => localStorage.setItem(WELCOMED, '1')
export const guideSeen = () => { save(SEEN, 1); localStorage.removeItem(STEP) }
export const newsSeen = () => save(LAST_SEEN, appVersion())

// ------------------------------------------------------------------ pedidos das outras telas

export type Spot = { to: string; target: string; title: string; text: string }
export type Ask = { tour: true } | { spot: Spot } | { news: true }
const EVENT = 'anime-onboarding'
/** Pede o guia de novo, um ponto iluminado ou as novidades, de qualquer tela. */
export const ask = (a: Ask) => window.dispatchEvent(new CustomEvent(EVENT, { detail: a }))
export function onAsk(f: (a: Ask) => void) {
  const on = (e: Event) => f((e as CustomEvent<Ask>).detail)
  window.addEventListener(EVENT, on)
  return () => window.removeEventListener(EVENT, on)
}
