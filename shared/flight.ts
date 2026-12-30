import { animate, done, reduced, TIME, type Box } from './motion'

/**
 * A capa que voa da fileira até o cabeçalho do título. Quem é tocado chama {@link launch}; a página que abre chama
 * {@link land} com o lugar da capa e {@link arrived} quando os dados chegam. Se eles demorarem, a cópia some num fade.
 */

type Flight = { el: HTMLElement; from: Box; landed: boolean; ready: boolean; flown: boolean; late: number }
let flight: Flight | null = null

const boxOf = (el: Element): Box => { const r = el.getBoundingClientRect(); return { left: r.left, top: r.top, width: r.width, height: r.height } }

function drop(f: Flight, fade = true) {
  if (flight === f) { flight = null; delete document.documentElement.dataset.flight }
  clearTimeout(f.late)
  if (!fade) { f.el.remove(); return }
  done(f.el.animate([{ opacity: 1 }, { opacity: 0 }], { duration: TIME.still, fill: 'forwards' })).then(() => f.el.remove())
}

/** {@code from}: a imagem tocada (ou quem a contém). */
export function launch(from: Element | null | undefined) {
  if (flight) drop(flight, false)
  const img = from instanceof HTMLImageElement ? from : from?.querySelector('img')
  if (!img || !img.complete || !img.naturalWidth || reduced()) return
  const box = boxOf(img)
  if (!box.width || box.top > innerHeight || box.top + box.height < 0) return
  const el = document.createElement('div')
  el.className = 'flight'
  el.setAttribute('aria-hidden', 'true')
  el.style.cssText = `left:${box.left}px;top:${box.top}px;width:${box.width}px;height:${box.height}px`
  const copy = document.createElement('img')
  copy.src = img.currentSrc || img.src
  copy.alt = ''
  el.append(copy)
  document.body.append(el)
  document.documentElement.dataset.flight = ''
  const f: Flight = { el, from: box, landed: false, ready: false, flown: false, late: 0 }
  f.late = window.setTimeout(() => drop(f), TIME.patience)
  flight = f
}

const settle = (f: Flight) => { if (f.ready && f.flown) drop(f) }

/**
 * Leva a capa até {@code target}, num arco leve. {@code top}: em vez disso ela cresce até tomar a largura do topo da
 * tela (quando vem do carrossel) e {@code target} é o cabeçalho.
 */
export function land(target: Element | null, top = false) {
  const f = flight
  if (!f || f.landed || !target) return
  f.landed = true
  // com a capa no ar a tela só aparece, sem deslizar: o lugar do pouso não pode andar
  const page = target.closest<HTMLElement>('#root > div > .animate-fade')
  if (page) page.style.animation = 'fade var(--t-screen) ease-out'
  requestAnimationFrame(() => {
    if (flight !== f) return
    const to = boxOf(target)
    if (!to.width) { drop(f); return }
    const s = to.width / f.from.width
    const dx = to.left - f.from.left, dy = to.top - f.from.top
    const end = `translate(${dx}px,${dy}px) scale(${s})`
    const a = top
      ? animate(f.el, [
        { transform: 'translate(0px,0px) scale(1)', clipPath: 'inset(0px 0px 0px round 16px)' },
        { transform: end, clipPath: `inset(0px 0px ${Math.max(0, f.from.height - to.height / s)}px round 0px)` },
      ], { duration: TIME.fly, keep: true })
      : animate(f.el, [
        { transform: 'translate(0px,0px) scale(1)' },
        // no meio do caminho a capa passa por fora da linha reta
        { transform: `translate(${dx * 0.55 + Math.sign(dx || 1) * 14}px,${dy * 0.55 - 26}px) scale(${1 + (s - 1) * 0.55 + 0.04})`, offset: 0.45 },
        { transform: end },
      ], { duration: TIME.fly, easing: 'cubic-bezier(.35,.1,.2,1)', keep: true })
    done(a).then(() => { f.flown = true; settle(f) })
  })
}

/** Os dados do título chegaram e o cabeçalho de verdade está na tela. */
export function arrived() {
  if (!flight) return
  flight.ready = true
  settle(flight)
}

/** Saiu para outra tela antes de a capa pousar ({@code gone}: a página não voltou a montar em seguida). */
export function leaveFlight(gone: () => boolean) {
  const f = flight
  if (f?.landed) setTimeout(() => { if (flight === f && gone()) drop(f) })
}

/** Todo cartaz que leva a um título já sai voando no toque: vale para as fileiras, as grades e a busca. */
export function installFlights() {
  // na captura: depois do clique a tela já pode ter sido trocada, e a imagem não estaria mais no lugar
  document.addEventListener('click', (e) => {
    if (e.button || e.ctrlKey || e.metaKey || e.shiftKey) return
    const a = (e.target as Element).closest?.<HTMLAnchorElement>('a[href]')
    if (!a || !/^#\/(anime|titulo)\//.test(a.getAttribute('href') ?? '')) return
    const img = a.querySelector('img')
    // só cartaz em pé: as imagens deitadas não viram a capa do cabeçalho
    if (!img || img.clientHeight <= img.clientWidth) return
    const was = location.hash
    launch(img)
    const f = flight
    // o clique era o fim de um arrasto da fileira: ninguém saiu do lugar
    setTimeout(() => { if (f && flight === f && location.hash === was) drop(f, false) }, 60)
  }, true)
}
