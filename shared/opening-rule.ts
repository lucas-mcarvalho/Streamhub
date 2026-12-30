/** Quando a abertura aparece, espera e sai. A mesma regra do Android e da TV (android-anime/.../OpeningRule.kt). */

/** daqui em diante a espera é longa: o personagem e o que está carregando */
export const WAIT = 1500
/** ninguém fica preso: passou disto, entra e a própria tela mostra o erro */
export const LIMIT = 8000

export type Step = 'draw' | 'wait' | 'reveal'

/** Só com o app fechado: a página recarregada (como ao apagar os dados) volta direto. */
export const shows = (o: { platform?: string; seen: boolean }) => o.platform === 'windows' && !o.seen

export const step = (elapsed: number, ready: boolean, failed: boolean): Step =>
  ready || failed || elapsed >= LIMIT ? 'reveal' : elapsed >= WAIT ? 'wait' : 'draw'
