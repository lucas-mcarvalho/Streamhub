import { useEffect, useState } from 'react'
import { getJson } from './http'
import { appVersion, isDesktop, isNative, nativeCall } from './native'
import { keepNotes } from './news'
import { load, save } from './store'

/**
 * Atualização do app pelas releases do GitHub: acha a mais nova com o APK do app Animes, compara com a versão
 * instalada, baixa (conferindo o SHA-256 que o GitHub informa) e abre o instalador do Android.
 */

export const REPO = 'lucas-mcarvalho/Streamhub'
const MOBILE_APK = /^StreamHub-Anime.*\.apk$/i
// computador: o arquivo do programa na release `desktop-vX.Y.Z` (um por sistema)
const APK = isDesktop ? (window.Native?.platform === 'windows' ? /^Animes-windows-x64\.exe$/i : /^Animes-linux-x86_64$/i) : MOBILE_APK
const CHECKED = 'anime.update.checked'
const DISMISSED = 'anime.update.dismissed'
const EVERY = 12 * 3600_000

export type Release = { version: string; tag: string; notes: string; url: string; size: number; sha256?: string; page: string; published: string }
type GhAsset = { name: string; browser_download_url: string; size: number; digest?: string | null }
type GhRelease = { tag_name: string; name?: string; body?: string; html_url: string; draft: boolean; prerelease: boolean; published_at: string; assets: GhAsset[] }

/** "v0.7.0", "v.0.4.0", "0.7" → [0, 7, 0]. */
export function versionOf(text: string): number[] | null {
  const m = /(\d+)\.(\d+)(?:\.(\d+))?/.exec(text)
  return m ? [Number(m[1]), Number(m[2]), Number(m[3] ?? 0)] : null
}

/** Positivo se {@code a} é mais nova que {@code b}. */
export function compareVersions(a: string, b: string) {
  const x = versionOf(a), y = versionOf(b)
  if (!x || !y) return x ? 1 : y ? -1 : 0
  for (let i = 0; i < 3; i++) if (x[i] !== y[i]) return x[i] - y[i]
  return 0
}

/** A release mais nova (sem rascunhos nem pré-lançamentos) que traz o APK do app. */
export function pickRelease(list: GhRelease[]): Release | null {
  const ok = list.filter((r) => !r.draft && !r.prerelease && r.assets.some((a) => APK.test(a.name)) && versionOf(r.tag_name))
    .sort((a, b) => compareVersions(b.tag_name, a.tag_name))
  const r = ok[0]
  if (!r) return null
  const a = r.assets.find((x) => APK.test(x.name))!
  const v = versionOf(r.tag_name)!.join('.')
  return {
    version: v, tag: r.tag_name, notes: (r.body ?? '').trim(), url: a.browser_download_url, size: a.size,
    sha256: a.digest?.startsWith('sha256:') ? a.digest.slice(7) : undefined, page: r.html_url, published: r.published_at,
  }
}

export async function latestRelease(): Promise<Release | null> {
  const list = await getJson<GhRelease[]>(`https://api.github.com/repos/${REPO}/releases?per_page=20`, {
    headers: { Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28' }, timeout: 20000,
  })
  return pickRelease(list)
}

// ------------------------------------------------------------------ estado compartilhado (Mais e o aviso da tela inicial)

export type UpdateState =
  | { step: 'idle' } | { step: 'checking' } | { step: 'none'; checked: number }
  | { step: 'available'; release: Release } | { step: 'downloading'; release: Release; done: number; total: number }
  | { step: 'ready'; release: Release } | { step: 'permission'; release: Release } | { step: 'error'; error: string; release?: Release }

let state: UpdateState = { step: 'idle' }
const listeners = new Set<(s: UpdateState) => void>()
function set(s: UpdateState) { state = s; listeners.forEach((l) => l(s)) }

export function useUpdate(): UpdateState {
  const [s, setS] = useState(state)
  useEffect(() => { listeners.add(setS); setS(state); return () => { listeners.delete(setS) } }, [])
  return s
}

export const currentVersion = () => appVersion()

/** Procura atualização. Sem {@code force}, no máximo a cada 12 h (a abertura do app chama assim). */
export async function checkUpdate(force = false) {
  if (!isNative) return
  if (!force && Date.now() - load<number>(CHECKED, 0) < EVERY) return
  if (state.step === 'checking' || state.step === 'downloading') return
  set({ step: 'checking' })
  try {
    const r = await latestRelease()
    save(CHECKED, Date.now())
    // as notas já ficam guardadas: depois de instalar, as novidades abrem mesmo sem internet
    if (r && compareVersions(r.version, currentVersion()) > 0) keepNotes(r.version, r.notes)
    set(r && compareVersions(r.version, currentVersion()) > 0 ? { step: 'available', release: r } : { step: 'none', checked: Date.now() })
  } catch (e) {
    set(force ? { step: 'error', error: (e as Error).message } : { step: 'idle' })
  }
}

/** O aviso da tela inicial foi fechado para esta versão. */
export const dismissed = (v: string) => load<string>(DISMISSED, '') === v
export const dismiss = (v: string) => save(DISMISSED, v)

type NativeUpdate = { state: 'idle' | 'downloading' | 'ready' | 'error'; done?: number; total?: number; error?: string }

/** Baixa o APK e abre o instalador. */
export async function installUpdate(release: Release) {
  if (state.step === 'downloading') return
  keepNotes(release.version, release.notes)
  try {
    if (state.step !== 'ready' && state.step !== 'permission') {
      set({ step: 'downloading', release, done: 0, total: release.size })
      await nativeCall<NativeUpdate>('update.download', { url: release.url, size: release.size, sha256: release.sha256 ?? '' })
      while (true) {
        await new Promise((r) => setTimeout(r, 400))
        const st = await nativeCall<NativeUpdate>('update.status', {})
        if (st.state === 'downloading') set({ step: 'downloading', release, done: st.done ?? 0, total: st.total || release.size })
        else if (st.state === 'ready') break
        else throw new Error(st.error || 'Falha ao baixar a atualização')
      }
      set({ step: 'ready', release })
    }
    const r = await nativeCall<{ ok: boolean; permission?: boolean; error?: string }>('update.install', {})
    if (r.permission) set({ step: 'permission', release })
    else if (!r.ok) throw new Error(r.error || 'Não deu para abrir o instalador')
    else set({ step: 'ready', release })
  } catch (e) {
    set({ step: 'error', error: (e as Error).message, release })
  }
}
