import { useEffect, useRef, type RefObject } from 'react'
import { backStack } from './ui'

/**
 * Janela que toma a tela: o foco não sai dela, o atalho da busca não passa por cima e o voltar (Android, Esc, Alt+←)
 * chama {@code back}, que diz se cuidou dele.
 */
export function useTrap(root: RefObject<HTMLElement>, back: () => boolean) {
  const cb = useRef(back)
  cb.current = back
  useEffect(() => {
    const was = document.activeElement as HTMLElement | null, overflow = document.body.style.overflow
    const f = () => cb.current()
    const key = (e: KeyboardEvent) => {
      if (e.key.toLowerCase() === 'k' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); e.stopImmediatePropagation() }
      if (e.key !== 'Tab') return
      const all = Array.from(root.current?.querySelectorAll<HTMLElement>('button:not(:disabled), a[href]') ?? [])
      e.preventDefault()
      all[(all.indexOf(document.activeElement as HTMLElement) + (e.shiftKey ? -1 : 1) + all.length) % all.length]?.focus()
    }
    document.body.style.overflow = 'hidden'
    backStack.push(f)
    window.addEventListener('keydown', key, true)
    return () => {
      window.removeEventListener('keydown', key, true)
      const i = backStack.lastIndexOf(f)
      if (i >= 0) backStack.splice(i, 1)
      document.body.style.overflow = overflow
      if (was?.isConnected) was.focus({ preventScroll: true })
    }
  }, []) // eslint-disable-line react-hooks/exhaustive-deps
}
