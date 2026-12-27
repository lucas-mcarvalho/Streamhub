import { isAndroid } from './native'
import { useEffect, useState } from 'react'

/** Dados guardados no aparelho (localStorage do app): preferências, Minha lista e o progresso de cada anime. */

export function load<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key)
    return raw == null ? fallback : (JSON.parse(raw) as T)
  } catch { return fallback }
}

export function save<T>(key: string, value: T) {
  localStorage.setItem(key, JSON.stringify(value))
  window.dispatchEvent(new CustomEvent('store', { detail: key }))
}

/** Valor guardado que atualiza a tela quando muda em qualquer parte do app. */
export function useStored<T>(key: string, fallback: T): [T, (v: T) => void] {
  const [v, setV] = useState<T>(() => load(key, fallback))
  useEffect(() => {
    const on = (e: Event) => { if ((e as CustomEvent).detail === key) setV(load(key, fallback)) }
    window.addEventListener('store', on)
    return () => window.removeEventListener('store', on)
  }, [key]) // eslint-disable-line react-hooks/exhaustive-deps
  return [v, (nv: T) => save(key, nv)]
}

// ------------------------------------------------------------------ preferências

export type ThemeMode = 'dark' | 'light' | 'amoled' | 'system'
export type Settings = {
  theme: ThemeMode; accent: string; translate: boolean; autoNext: boolean; subtitleSize: 'p' | 'm' | 'g'
  /** pula a abertura sozinho quando o AniSkip conhece os tempos */
  autoSkip: boolean
  /** mostrar fontes de torrent (tocam pelo próprio app, baixando enquanto assiste) */
  torrents: boolean
}
export const SETTINGS_KEY = 'anime.settings'
export const DEFAULT_SETTINGS: Settings = { theme: 'dark', accent: isAndroid ? 'menta' : 'vermelho', translate: true, autoNext: true, subtitleSize: 'm', autoSkip: false, torrents: true }
export const getSettings = () => ({ ...DEFAULT_SETTINGS, ...load<Partial<Settings>>(SETTINGS_KEY, {}) })
export function useSettings(): [Settings, (patch: Partial<Settings>) => void] {
  const [s, set] = useStored<Partial<Settings>>(SETTINGS_KEY, {})
  const full = { ...DEFAULT_SETTINGS, ...s }
  return [full, (patch) => set({ ...full, ...patch })]
}

// ------------------------------------------------------------------ Minha lista e Continuar assistindo

/** Resumo de um título para as listas (anime do AniList ou título de catálogo de addon). */
export type Saved = { ref: string; title: string; cover?: string; banner?: string; added: number }
export const LIST_KEY = 'anime.mylist'

export function toggleList(item: Omit<Saved, 'added'>) {
  const list = load<Saved[]>(LIST_KEY, [])
  const has = list.some((x) => x.ref === item.ref)
  save(LIST_KEY, has ? list.filter((x) => x.ref !== item.ref) : [{ ...item, added: Date.now() }, ...list])
  return !has
}

/** Onde parou: por título (ref) o último episódio visto e a posição dentro dele. */
export type Progress = {
  ref: string; title: string; cover?: string; banner?: string; episode?: number; episodeTitle?: string
  position: number; duration: number; updated: number; finished?: boolean
}
export const HISTORY_KEY = 'anime.history'
/** Episódios já vistos até o fim, por título: "ref" → números. */
export const WATCHED_KEY = 'anime.watched'

export function saveProgress(p: Progress) {
  const all = load<Record<string, Progress>>(HISTORY_KEY, {})
  all[p.ref] = p
  const entries = Object.values(all).sort((a, b) => b.updated - a.updated).slice(0, 80)
  save(HISTORY_KEY, Object.fromEntries(entries.map((e) => [e.ref, e])))
  if (p.finished && p.episode != null) {
    const w = load<Record<string, number[]>>(WATCHED_KEY, {})
    w[p.ref] = [...new Set([...(w[p.ref] ?? []), p.episode])]
    save(WATCHED_KEY, w)
  }
}

export function removeProgress(ref: string) {
  const all = load<Record<string, Progress>>(HISTORY_KEY, {})
  delete all[ref]
  save(HISTORY_KEY, all)
}

/** Posição salva de um episódio (para o player continuar de onde parou). */
export const POS_KEY = (ref: string, ep?: number) => `pos:${ref}:${ep ?? 0}`
