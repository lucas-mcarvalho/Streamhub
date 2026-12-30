import { animate, growFrames, reduced, TIME } from './motion'

/**
 * O botão Assistir cresce até virar a tela enquanto o player abre por cima. É só imagem: o player é chamado na mesma hora
 * e não espera por ela.
 */
export function curtain(from: Element | null | undefined, image?: string, ms: number = TIME.fly) {
  const b = from?.getBoundingClientRect()
  if (!b?.width || reduced()) return
  const el = document.createElement('div')
  el.className = 'curtain'
  el.setAttribute('aria-hidden', 'true')
  if (image) {
    const img = document.createElement('img')
    img.src = image; img.alt = ''
    el.append(img)
  }
  const paint = document.createElement('span')
  el.append(paint)
  document.body.append(el)
  // no computador o player já está por baixo: a cortina sai assim que cobre a tela
  const cover = window.Native?.platform === 'windows'
  let gone = false
  const drop = () => { if (gone) return; gone = true; document.removeEventListener('visibilitychange', drop); el.remove() }
  animate(el, growFrames(b, { left: 0, top: 0, width: innerWidth, height: innerHeight }, 12, 0), { duration: ms })
  paint.animate([{ opacity: 1 }, { opacity: 0 }], { duration: ms, easing: 'ease-in', fill: 'forwards' })
  // o player nativo cobriu o app (a página fica escondida), ou o player do computador já está na tela
  document.addEventListener('visibilitychange', drop)
  setTimeout(() => { const a = el.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.screen, fill: 'forwards' }); a.onfinish = drop; setTimeout(drop, TIME.screen + 100) }, ms + (cover ? 0 : 500))
}
