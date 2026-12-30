import { animate, CURVE, done, reduced, TIME } from './motion'
import { step } from './opening-rule'

/**
 * A abertura vista pelo app web. No Android ela é nativa (Opening.kt) e o app só avisa que a primeira tela está desenhada;
 * no Windows ela está no próprio index.html (shared/opening-page.ts) e sai daqui. Nos outros lugares não existe.
 */

type Host = { ready?: () => boolean; loading?: (text: string) => void }
type Page = { t0: number; say(text: string): void; stop(): void }
declare global { interface Window { __reveal?: () => void; __opened?: () => void; __opening?: Page } }

let finish = () => {}
let over = false
/** Resolve quando a abertura saiu: só então vêm guia, novidades e aviso de atualização. */
export const opened = new Promise<void>((r) => { finish = () => { over = true; r() } })
export const isOpened = () => over

const host = () => (window as unknown as { Native?: Host }).Native
/** O que está carregando agora, para a espera longa. */
export function loading(text: string) {
  if (over) return
  if (typeof host()?.loading === 'function') host()!.loading!(text)
  window.__opening?.say(text)
}

let told = false
/** Primeira tela desenhada (com os dados salvos ou os esqueletos). {@code styles}: folha de estilo que ainda carrega. */
export function screenReady(styles?: Promise<unknown>) {
  if (told) return
  told = true
  Promise.resolve(styles).then(() => new Promise((r) => {
    // dois quadros: o primeiro já foi para a tela. Com a janela escondida não há quadros, e o tempo resolve
    requestAnimationFrame(() => requestAnimationFrame(r)); setTimeout(r, 200)
  })).then(() => {
    if (window.__opening) return reveal(window.__opening)
    if (typeof host()?.ready !== 'function') return finish()
    // os blocos já esperam no começo da subida: se só fossem para lá na revelação, apareceriam, sumiriam e subiriam
    const up = rise(30)
    up.forEach((a) => a.pause())
    const go = () => up.forEach((a) => { if (a.playState === 'paused') a.play() })
    window.__reveal = go
    window.__opened = () => { go(); finish() }
    if (!host()!.ready!()) { up.forEach((a) => a.cancel()); return finish() }
    // se o aviso do fim se perder, o app não fica esperando
    setTimeout(window.__opened, 2500)
  })
}

/** Os blocos do início sobem em cascata. Só os que aparecem na tela. */
function rise(gap: number): Animation[] {
  const home = document.querySelector('[data-home]')
  if (!home || reduced()) return []
  const blocks = [...home.children].flatMap((e) => (e.hasAttribute('data-group') ? [...e.children] : [e]))
    .filter((e) => { const r = e.getBoundingClientRect(); return r.height > 0 && r.top < innerHeight })
  return blocks.map((e, i) => animate(e, [{ transform: 'translateY(26px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: TIME.fly, delay: i * gap }))
}

/** Windows: a logo voa num arco até o lugar dela no menu, os itens entram da esquerda e o conteúdo sobe. */
async function reveal(page: Page) {
  page.stop()
  const box = document.getElementById('opening')
  const logo = box?.querySelector<HTMLElement>('[data-logo]')
  const target = document.querySelector<HTMLElement>('[data-opening-target]')
  if (!box || step(performance.now() - page.t0, true, false) !== 'reveal') return finish()
  box.style.pointerEvents = 'none'
  const back = box.querySelector('[data-ground]')!
  if (reduced() || !logo || !target) {
    await done(box.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.still, fill: 'forwards' }))
  } else {
    const a = logo.getBoundingClientRect(), b = target.getBoundingClientRect()
    const dx = b.left + b.width / 2 - a.left - a.width / 2, dy = b.top + b.height / 2 - a.top - a.height / 2, s = b.width / a.width
    const arc = Array.from({ length: 13 }, (_, i) => { const k = i / 12; return { transform: `translate(${dx * k}px,${dy * k - Math.sin(Math.PI * k) * 46}px) scale(${1 + (s - 1) * k})` } })
    back.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.screen, fill: 'forwards', easing: 'ease-out' })
    box.querySelector('[data-wait]')?.animate([{ opacity: 0 }], { duration: TIME.tap, fill: 'forwards' })
    target.animate([{ opacity: 0 }, { opacity: 0, offset: 0.8 }, { opacity: 1 }], { duration: TIME.fly })
    document.querySelectorAll('nav a, nav p').forEach((e, i) => animate(e, [{ transform: 'translateX(-22px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: TIME.screen, delay: i * 25 }))
    rise(40)
    const fly = logo.animate(arc, { duration: TIME.fly, easing: CURVE, fill: 'forwards' })
    logo.animate([{ opacity: 1 }, { opacity: 1, offset: 0.8 }, { opacity: 0 }], { duration: TIME.fly, fill: 'forwards' })
    await done(fly)
  }
  box.remove()
  finish()
}
