import { isNative, nativeCall } from './native'
import { load, save } from './store'
import type { Source } from './addons'

/**
 * TorBox: serviço que baixa torrents nos servidores dele e entrega o arquivo por link direto. Com a chave da pessoa
 * (guardada só no aparelho), os torrents que já estão no cache do TorBox tocam na hora, como uma fonte direta, sem
 * baixar nada pelo celular. Os que não estão continuam pelo torrent no próprio aparelho.
 */

const API = 'https://api.torbox.app/v1/api'
export const TORBOX_KEY = 'filmes.torbox'
export const torboxKey = () => load<string>(TORBOX_KEY, '').trim()
export const setTorboxKey = (k: string) => { save(TORBOX_KEY, k.trim()); cache.clear() }

type Reply<T> = { success?: boolean; detail?: string; error?: string | null; data?: T }

async function call<T>(path: string, o: { key?: string; form?: Record<string, string>; timeout?: number } = {}): Promise<T> {
  const key = o.key ?? torboxKey()
  if (!key) throw new Error('Coloque a chave do TorBox em Mais → TorBox')
  const url = API + path
  const headers: Record<string, string> = { Authorization: 'Bearer ' + key, Accept: 'application/json' }
  const body = o.form ? new URLSearchParams(o.form).toString() : undefined
  if (body) headers['Content-Type'] = 'application/x-www-form-urlencoded'
  const method = body ? 'POST' : 'GET'
  let status: number, text: string
  if (isNative) {
    const r = await nativeCall<{ status: number; body: string }>('http', { url, method, headers, body: body ?? null, timeout: o.timeout ?? 20000 })
    status = r.status; text = r.body
  } else {
    const r = await fetch(url, { method, headers, body })
    status = r.status; text = await r.text()
  }
  let j: Reply<T>
  try { j = JSON.parse(text) as Reply<T> } catch { throw new Error(status === 401 || status === 403 ? 'Chave do TorBox recusada' : `TorBox fora do ar (${status})`) }
  if (status === 401 || status === 403 || j.error === 'AUTH_ERROR' || j.error === 'BAD_TOKEN') throw new Error('Chave do TorBox recusada: confira em Mais → TorBox')
  if (!j.success) throw new Error(j.detail || j.error || `TorBox respondeu ${status}`)
  return j.data as T
}

// ------------------------------------------------------------------ conta

export type Account = { plan: number; expires?: string; email?: string }
const PLANS: Record<number, string> = { 0: 'Grátis', 1: 'Essential', 2: 'Pro', 3: 'Standard' }
export const planName = (p: number) => PLANS[p] ?? `Plano ${p}`

/** Confere a chave: devolve o plano e até quando vale. */
export async function account(key?: string): Promise<Account> {
  const d = await call<{ plan?: number; premium_expires_at?: string; email?: string }>('/user/me', { key })
  return { plan: d.plan ?? 0, expires: d.premium_expires_at, email: d.email }
}

// ------------------------------------------------------------------ cache

type CachedFile = { id: number; name: string; short_name?: string; size: number; opensubtitles_hash?: string | null; mimetype?: string }
type CachedTorrent = { hash: string; name: string; size: number; files?: CachedFile[] }
/** hash → está no cache do TorBox (por 10 minutos) */
const cache = new Map<string, { at: number; on: boolean }>()
const TTL = 10 * 60_000

/**
 * Quais destes torrents já estão prontos no TorBox (tocam na hora). Pergunta só pelos que não foram consultados há
 * pouco, em lotes de 50.
 */
export async function cachedHashes(hashes: string[]): Promise<Set<string>> {
  const now = Date.now()
  const want = [...new Set(hashes.map((h) => h.toLowerCase()).filter((h) => /^[0-9a-f]{40}$/.test(h)))]
  const ask = want.filter((h) => { const c = cache.get(h); return !c || now - c.at > TTL })
  for (let i = 0; i < ask.length; i += 50) {
    const part = ask.slice(i, i + 50)
    const found = await call<CachedTorrent[]>(`/torrents/checkcached?hash=${part.join(',')}&format=list`)
    const on = new Set((found ?? []).map((t) => t.hash.toLowerCase()))
    for (const h of part) cache.set(h, { at: now, on: on.has(h) })
  }
  return new Set(want.filter((h) => cache.get(h)?.on))
}

// ------------------------------------------------------------------ tocar

const VIDEO = /\.(mkv|mp4|m4v|avi|mov|webm|ts|m2ts|wmv|flv)$/i
const fileName = (n: string) => n.split('/').pop()!
const base = (n: string) => fileName(n).toLowerCase()

/** Nome com temporada e episódio ("S02E05", "2x05"). */
const SEASON_EP = /(?:S\d{1,2}[ ._-]?E\d{1,3}|\b\d{1,2}x\d{2})(?![0-9])/i

/**
 * O nome do arquivo é deste episódio? Aceita "S01E05", "E05", "Episódio 5", " - 05 ", "[05]", "05v2"; não confunde 5
 * com 15, 50 ou 1080p.
 */
export function isEpisode(name: string, n: number, season = 0) {
  // série com temporada conhecida (pacotes "S01-S05"): se o nome diz a temporada, ela tem de bater
  if (season > 0 && SEASON_EP.test(name)) return new RegExp(`(?:S0*${season}[ ._-]?E0*${n}(?![0-9])|\\b0*${season}x0*${n}(?![0-9]))`, 'i').test(name)
  const e = `0*${n}(?:v\\d)?`
  return new RegExp(`(?:\\bS\\d{1,2}[ ._-]?E${e}(?![0-9])|\\bE(?:p(?:is[oó]dio|isode)?)?[ ._-]*${e}(?![0-9])|(?:^|[ ._])-[ ._]*${e}(?![0-9])|\\[${e}\\]|#${e}(?![0-9]))`, 'i').test(name)
}

/**
 * Arquivo do torrent que a fonte indica:
 * 1. pelo nome que o addon informou;
 * 2. pelo número do arquivo, se o nome dele bate com o episódio (nos pacotes de temporada, o número que o addon manda
 *    nem sempre é o do TorBox: o "arquivo 0" pode ser o episódio 07);
 * 3. pelo número do episódio no nome;
 * 4. pelo número do arquivo; 5. o maior vídeo.
 */
export function chooseFile(files: CachedFile[], hint: { filename?: string; fileIdx?: number; episodes?: (number | undefined)[]; season?: number }): CachedFile | undefined {
  const videos = files.filter((f) => VIDEO.test(f.name) || f.mimetype?.startsWith('video/'))
  if (hint.filename) {
    const want = base(hint.filename)
    const byName = videos.find((f) => base(f.short_name || f.name) === want) ?? videos.find((f) => base(f.name).includes(want) || want.includes(base(f.name)))
    if (byName) return byName
  }
  const byIdx = hint.fileIdx != null && hint.fileIdx >= 0 ? videos.find((f) => f.id === hint.fileIdx) : undefined
  const eps = [...new Set((hint.episodes ?? []).filter((n): n is number => !!n && n > 0))]
  if (eps.length && videos.length > 1) {
    const isEp = (f: CachedFile) => eps.some((n) => isEpisode(fileName(f.short_name || f.name), n, hint.season))
    if (byIdx && isEp(byIdx)) return byIdx
    const match = videos.filter(isEp).sort((a, b) => b.size - a.size)[0]
    if (match) return match
  }
  return byIdx ?? [...videos].sort((a, b) => b.size - a.size)[0]
}

export type TorboxLink = { url: string; filename: string; size: number; videoHash?: string }

type MyTorrent = { id: number; hash: string; name: string; download_present?: boolean; download_finished?: boolean; download_state?: string; files?: CachedFile[] }

/**
 * Link direto do arquivo desta fonte: adiciona o torrent na conta (se estiver no cache, entra pronto), escolhe o
 * arquivo e pede o link. Só para torrents que estão no cache: os outros levariam minutos para o TorBox baixar.
 */
export async function torboxLink(s: Source, episodes: (number | undefined)[] = [], season?: number): Promise<TorboxLink> {
  const hash = (s.infoHash ?? /btih:([0-9a-f]{40})/i.exec(s.magnet ?? '')?.[1])?.toLowerCase()
  if (!hash) throw new Error('Fonte sem o hash do torrent')
  const magnet = s.magnet ?? `magnet:?xt=urn:btih:${hash}` + (s.trackers ?? []).map((t) => '&tr=' + encodeURIComponent(t)).join('')
  const added = await call<{ torrent_id?: number; queued_id?: number }>('/torrents/createtorrent', { form: { magnet }, timeout: 30000 })
  if (added?.torrent_id == null) throw new Error('O TorBox pôs o torrent na fila (limite de downloads da conta): tente de novo em instantes')
  const key = torboxKey()
  let t: MyTorrent | undefined
  for (let i = 0; i < 6; i++) {
    t = await call<MyTorrent>(`/torrents/mylist?id=${added.torrent_id}&bypass_cache=true`)
    if (t?.download_present && t.files?.length) break
    await new Promise((r) => setTimeout(r, 1000))
  }
  if (!t?.download_present || !t.files?.length) throw new Error('Este torrent ainda não está pronto no TorBox: escolha outra fonte ⚡')
  const f = chooseFile(t.files, { filename: s.filename, fileIdx: s.fileIdx, episodes, season })
  if (!f) throw new Error('Nenhum vídeo neste torrent')
  const url = await call<string>(`/torrents/requestdl?token=${encodeURIComponent(key)}&torrent_id=${t.id}&file_id=${f.id}&redirect=false`, { timeout: 30000 })
  if (!url || !/^https?:\/\//.test(url)) throw new Error('O TorBox não devolveu o link do arquivo')
  return { url, filename: fileName(f.short_name || f.name), size: f.size, videoHash: f.opensubtitles_hash ?? undefined }
}
