import { catalog, meta, type MetaPreview } from './addons'
import { findCatalog } from './catalog'
import { HISTORY_KEY, LIST_KEY, load, type Progress, type Saved } from './store'

/**
 * Recomendações da tela inicial, a partir do que foi assistido (como nos serviços de streaming): "Recomendados para você"
 * (mistura) e "Porque você assistiu …" para os títulos mais recentes. O protocolo dos addons não tem "títulos parecidos":
 * usa o catálogo do TMDB pelos gêneros do título, com os de mais gêneros em comum primeiro.
 */

export type RecSource = { type: 'movie' | 'series'; id: string; title: string }
export type RecRow = { key: string; title: string; subtitle?: string; items: MetaPreview[] }

const SOURCES = 4

/** Os títulos mais recentes do histórico (um por título). */
export function sources(): RecSource[] {
  const history = Object.values(load<Record<string, Progress>>(HISTORY_KEY, {})).sort((a, b) => b.updated - a.updated)
  const out: RecSource[] = []
  for (const p of history) {
    const [type, id] = p.ref.split('|')
    if ((type === 'movie' || type === 'series') && id && !out.some((o) => o.type === type && o.id === id)) out.push({ type, id, title: p.title })
    if (out.length === SOURCES) break
  }
  return out
}

const norm = (t: string) => t.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^a-z0-9]+/g, ' ').trim()

/** O que já foi visto ou guardado (por id e por nome): não volta como sugestão. */
function known(): { refs: Set<string>; names: Set<string> } {
  const history = Object.values(load<Record<string, Progress>>(HISTORY_KEY, {}))
  const saved = load<Saved[]>(LIST_KEY, [])
  return { refs: new Set([...history.map((p) => p.ref), ...saved.map((s) => s.ref)]), names: new Set([...history.map((p) => norm(p.title)), ...saved.map((s) => norm(s.title))]) }
}

const genresOf = (m?: Pick<MetaPreview, 'genres' | 'genre'>) => m?.genres ?? m?.genre ?? []

async function forTitle(src: RecSource, skip: ReturnType<typeof known>): Promise<MetaPreview[]> {
  const m = await meta(src.type, src.id).catch(() => undefined)
  const mine = new Set(genresOf(m).map((g) => g.toLowerCase()))
  const found = findCatalog(src.type, 'tmdb.top')
  if (!mine.size || !found) return []
  // os gêneros que o catálogo aceita, na ordem dos do título
  const options = found.catalog.extra?.find((e) => e.name === 'genre')?.options ?? []
  const offered = genresOf(m).map((g) => options.find((o) => o.toLowerCase() === g.toLowerCase())).filter((g): g is string => !!g).slice(0, 2)
  const pages = await Promise.all(offered.flatMap((genre) => [0, 20].map((skipN) => catalog(found.addon, found.catalog, undefined, { genre, skip: skipN }).catch(() => [] as MetaPreview[]))))
  const seen = new Set<string>()
  return pages.flat()
    .filter((x) => !seen.has(x.id) && seen.add(x.id))
    .filter((x) => !skip.refs.has(`${x.type}|${x.id}`) && !skip.names.has(norm(x.name)) && x.id !== src.id)
    .sort((a, b) => genresOf(b).filter((g) => mine.has(g.toLowerCase())).length - genresOf(a).filter((g) => mine.has(g.toLowerCase())).length)
}

/** As fileiras de recomendação; vazio enquanto nada foi assistido. */
export async function rows(): Promise<RecRow[]> {
  const src = sources()
  if (!src.length) return []
  const skip = known()
  const lists = await Promise.all(src.map((s) => forTitle(s, skip)))
  const mix: MetaPreview[] = []
  const seen = new Set<string>()
  for (let i = 0; i < Math.max(...lists.map((l) => l.length)); i++) for (const l of lists) if (l[i] && !seen.has(l[i].id)) { seen.add(l[i].id); mix.push(l[i]) }
  const out: RecRow[] = []
  if (mix.length) out.push({ key: 'mix', title: 'Recomendados para você', subtitle: 'Porque você assistiu ' + src.slice(0, 2).map((s) => s.title).join(' e '), items: mix.slice(0, 24) })
  src.forEach((s, i) => { if (lists[i].length) out.push({ key: `rec:${s.type}|${s.id}`, title: `Porque você assistiu ${s.title}`, items: lists[i].slice(0, 20) }) })
  return out
}

/** Filmes ou séries parecidos com {@code src} (mesmos gêneros no catálogo do TMDB), sem o que já foi visto ou guardado. */
export const similar = (src: RecSource) => forTitle(src, known()).then((l) => l.filter((x) => norm(x.name) !== norm(src.title)).slice(0, 20))
