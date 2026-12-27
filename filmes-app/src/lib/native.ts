/**
 * Ponte com o app Android. No APK, `window.Native` existe: as requisições saem pelo Android (sem as travas de CORS do
 * navegador), o teste da fonte lê o vídeo de verdade e o player é o nativo (ExoPlayer). No navegador (desenvolvimento),
 * tudo cai para fetch e um <video> simples.
 */

type Bridge = {
  /** 'linux' ou 'windows' no app de computador; ausente no Android */
  platform?: string
  request(id: string, json: string): void
  play(json: string): void
  setTheme(dark: boolean, accent: string, background: string): void
  toast(message: string): void
  openUrl(url: string): void
  version(): string
}

declare global {
  interface Window {
    Native?: Bridge
    __nativeDone?: (id: string, ok: boolean, data: string) => void
    __playerClosed?: (json: string) => void
    __nativeBack?: () => boolean
    /** o app foi para segundo plano: hora da cópia automática dos dados */
    __backup?: () => void
    /** o player do computador está aberto (ele cuida do teclado) */
    __playerOpen?: boolean
  }
}

export const isNative = typeof window !== 'undefined' && !!window.Native
/** App de computador (Linux): sem APK para atualizar e com o mpv como player. */
export const isDesktop = isNative && !!window.Native?.platform
export const isAndroid = isNative && !isDesktop

const waiting = new Map<string, { resolve: (v: unknown) => void; reject: (e: Error) => void }>()
let seq = 0

window.__nativeDone = (id, ok, data) => {
  const w = waiting.get(id)
  if (!w) return
  waiting.delete(id)
  if (ok) {
    try { w.resolve(JSON.parse(data)) } catch { w.resolve(data) }
  } else w.reject(new Error(data || 'Falha na conexão'))
}

/** Chama uma operação nativa ({@code op}: http, speed); a resposta chega por {@code __nativeDone}. */
export function nativeCall<T>(op: string, args: Record<string, unknown>): Promise<T> {
  const bridge = window.Native
  if (!bridge) return Promise.reject(new Error('Disponível só no app'))
  const id = 'n' + ++seq
  return new Promise<T>((resolve, reject) => {
    waiting.set(id, { resolve: resolve as (v: unknown) => void, reject })
    bridge.request(id, JSON.stringify({ op, ...args }))
  })
}

export function toast(message: string) {
  if (window.Native) window.Native.toast(message)
}

export function openExternal(url: string) {
  if (window.Native) window.Native.openUrl(url)
  else window.open(url, '_blank', 'noopener')
}

export const appVersion = () => (window.Native ? window.Native.version() : 'web')
