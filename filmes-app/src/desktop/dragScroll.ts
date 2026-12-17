// Arrastar com o mouse rola para o lado as fileiras e listas com rolagem horizontal (sem barra, como no celular).
// Um arrasto não conta como clique; um toque simples continua abrindo o cartaz.

function scroller(el: Element | null): HTMLElement | null {
  for (; el && el !== document.body; el = el.parentElement) {
    const h = el as HTMLElement
    if (h.scrollWidth > h.clientWidth + 1 && /(auto|scroll)/.test(getComputedStyle(h).overflowX)) return h
  }
  return null
}

export function enableDragScroll() {
  let box: HTMLElement | null = null
  let startX = 0
  let startLeft = 0
  let moved = false

  document.addEventListener('pointerdown', (e) => {
    if (e.pointerType !== 'mouse' || e.button !== 0) return
    const t = e.target as HTMLElement
    if (t.closest('input, textarea, select, [role="slider"]')) return
    box = scroller(t)
    startX = e.clientX
    startLeft = box?.scrollLeft ?? 0
    moved = false
  })
  document.addEventListener('pointermove', (e) => {
    if (!box || !(e.buttons & 1)) return
    const dx = e.clientX - startX
    if (!moved && Math.abs(dx) < 6) return
    if (!moved) { moved = true; document.body.style.userSelect = 'none'; box.style.scrollSnapType = 'none' }
    box.scrollLeft = startLeft - dx
  })
  const end = () => {
    if (box) box.style.scrollSnapType = ''
    box = null
    document.body.style.userSelect = ''
    // o clique que vem logo depois do arrasto é ignorado
    if (moved) setTimeout(() => { moved = false }, 0)
  }
  document.addEventListener('pointerup', end)
  document.addEventListener('pointercancel', end)
  document.addEventListener('click', (e) => { if (moved) { e.preventDefault(); e.stopPropagation() } }, true)
  // a roda do mouse sobre uma fileira a rola para o lado; no começo ou no fim dela, a página volta a rolar
  document.addEventListener('wheel', (e) => {
    if (e.ctrlKey || Math.abs(e.deltaY) <= Math.abs(e.deltaX)) return
    const el = scroller(e.target as Element)
    if (!el) return
    const dy = e.deltaMode === 1 ? e.deltaY * 40 : e.deltaY
    const max = el.scrollWidth - el.clientWidth
    if ((dy < 0 && el.scrollLeft <= 0) || (dy > 0 && el.scrollLeft >= max - 1)) return
    e.preventDefault()
    el.scrollBy({ left: dy * 1.5 })
  }, { passive: false })
  // imagens e links não podem iniciar o arrasto nativo do navegador
  document.addEventListener('dragstart', (e) => { if (scroller(e.target as Element)) e.preventDefault() })
}
