import { recommendations, type Anime } from './anilist'
import { HISTORY_KEY, LIST_KEY, load, type Progress, type Saved } from './store'

/**
 * Recomendações da tela inicial, a partir do que foi assistido (como nos serviços de streaming): "Recomendados para você"
 * (mistura) e "Porque você assistiu …" para os títulos mais recentes. Vêm das recomendações da comunidade da AniList.
 */

export type RecSource = { id: number; title: string }
export type RecRow = { key: string; title: string; subtitle?: string; items: Anime[] }

const SOURCES = 4
const idOf = (ref: string) => (ref.startsWith('anilist:') ? Number(ref.slice(8)) || undefined : undefined)

/** Os animes mais recentes do histórico (um por título). */
export function sources(): RecSource[] {
  const history = Object.values(load<Record<string, Progress>>(HISTORY_KEY, {})).sort((a, b) => b.updated - a.updated)
  const out: RecSource[] = []
  for (const p of history) {
    const id = idOf(p.ref)
    if (id && !out.some((o) => o.id === id)) out.push({ id, title: p.title })
    if (out.length === SOURCES) break
  }
  return out
}

/** O que já foi visto ou guardado: não volta como sugestão. */
function known(): Set<number> {
  const ids = [...Object.keys(load<Record<string, Progress>>(HISTORY_KEY, {})), ...load<Saved[]>(LIST_KEY, []).map((s) => s.ref)]
  return new Set(ids.map(idOf).filter((x): x is number => !!x))
}

async function forTitle(src: RecSource, skip: Set<number>): Promise<Anime[]> {
  const got = await recommendations(src.id).catch(() => [] as Anime[])
  return got.filter((a) => a.id !== src.id && !skip.has(a.id))
}

/** As fileiras de recomendação; vazio enquanto nada foi assistido. */
export async function rows(): Promise<RecRow[]> {
  const src = sources()
  if (!src.length) return []
  const skip = known()
  const lists = await Promise.all(src.map((s) => forTitle(s, skip)))
  // um de cada lista por vez, para misturar
  const mix: Anime[] = []
  const seen = new Set<number>()
  for (let i = 0; i < Math.max(...lists.map((l) => l.length)); i++) for (const l of lists) if (l[i] && !seen.has(l[i].id)) { seen.add(l[i].id); mix.push(l[i]) }
  const out: RecRow[] = []
  if (mix.length) out.push({ key: 'mix', title: 'Recomendados para você', subtitle: 'Porque você assistiu ' + src.slice(0, 2).map((s) => s.title).join(' e '), items: mix.slice(0, 24) })
  src.forEach((s, i) => { if (lists[i].length) out.push({ key: 'rec:' + s.id, title: `Porque você assistiu ${s.title}`, items: lists[i] }) })
  return out
}

/** Animes parecidos com {@code id} (recomendações da AniList), sem o que já foi visto ou guardado. */
export const similar = (id: number) => forTitle({ id, title: '' }, known()).then((l) => l.slice(0, 20))
