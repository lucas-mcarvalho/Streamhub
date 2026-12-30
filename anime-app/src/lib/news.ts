import { getJson } from './http'
import { appVersion, isDesktop } from './native'
import { load, save } from './store'

/**
 * Notas da versão instalada, tiradas da release do GitHub com a mesma versão. São guardadas ao achar a atualização e
 * antes de instalar, para as novidades abrirem sem internet na primeira vez que a versão nova roda.
 */

/** Fica com as outras "update.*": não vai no backup. */
export const NOTES = 'anime.update.notes'
const REPO = 'lucas-mcarvalho/Streamhub'
const KEEP = 3

export const tagOf = (version: string, desktop = isDesktop) => (desktop ? 'desktop-v' : 'v') + version

export function keepNotes(version: string, notes: string) {
  if (!notes.trim()) return
  const { [version]: _, ...rest } = load<Record<string, string>>(NOTES, {})
  save(NOTES, Object.fromEntries([...Object.entries(rest).slice(1 - KEEP), [version, notes.trim()]]))
}

/** As notas guardadas ou, na falta delas, as do GitHub. Null: não há notas (ou não há internet). */
export async function notesFor(version = appVersion()): Promise<string | null> {
  const kept = load<Record<string, string>>(NOTES, {})[version]
  if (kept) return kept
  try {
    const r = await getJson<{ body?: string }>(`https://api.github.com/repos/${REPO}/releases/tags/${tagOf(version)}`, {
      headers: { Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28' }, timeout: 8000,
    })
    if (!r.body?.trim()) return null
    keepNotes(version, r.body)
    return r.body.trim()
  } catch { return null }
}

export type Item = { title?: string; text: string }

const plain = (s: string) => s.replace(/\[([^\]]+)\]\([^)]*\)/g, '$1').replace(/\*\*|__|`/g, '').trim()

/** Os itens são as linhas que começam com "-". "**Título:** texto" vira título e texto. */
export function itemsOf(notes: string): Item[] {
  return notes.split(/\r?\n/).map((l) => /^\s*-\s+(.+)$/.exec(l)?.[1].trim()).filter((l): l is string => !!l).map((l) => {
    const m = /^\*\*(.+?):?\*\*:?\s*(?:[—–-]\s+)?(.*)$/.exec(l)
    return m && m[2] ? { title: plain(m[1]), text: plain(m[2]) } : { text: plain(l) }
  })
}
