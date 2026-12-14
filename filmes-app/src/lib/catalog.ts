import { active, catalog, type Addon, type Catalog, type MetaPreview } from './addons'

/**
 * Fileiras do catálogo de filmes e séries. Vêm do addon do TMDB (instalado com o app, em português); sem ele, o Início
 * mostra os catálogos dos addons que estiverem instalados.
 */

export type Kind = 'movie' | 'series'
export type RowDef = { key: string; title: string; type: Kind; catalog: string; genre?: string }

export const ROWS: RowDef[] = [
  { key: 'filmes-alta', title: 'Filmes em alta', type: 'movie', catalog: 'tmdb.trending' },
  { key: 'series-alta', title: 'Séries em alta', type: 'series', catalog: 'tmdb.trending' },
  { key: 'filmes-novos', title: 'Lançamentos', type: 'movie', catalog: 'tmdb.latest' },
  { key: 'series-novas', title: 'Séries novas', type: 'series', catalog: 'tmdb.latest' },
  { key: 'filmes-pop', title: 'Filmes populares', type: 'movie', catalog: 'tmdb.top' },
  { key: 'series-pop', title: 'Séries populares', type: 'series', catalog: 'tmdb.top' },
  { key: 'nacionais', title: 'Filmes em português', type: 'movie', catalog: 'tmdb.language', genre: 'Portuguese' },
  { key: 'acao', title: 'Ação', type: 'movie', catalog: 'tmdb.top', genre: 'Ação' },
  { key: 'comedia', title: 'Comédia', type: 'movie', catalog: 'tmdb.top', genre: 'Comédia' },
  { key: 'animacao', title: 'Animação', type: 'movie', catalog: 'tmdb.top', genre: 'Animação' },
  { key: 'terror', title: 'Terror', type: 'movie', catalog: 'tmdb.top', genre: 'Terror' },
  { key: 'series-drama', title: 'Séries de drama', type: 'series', catalog: 'tmdb.top', genre: 'Drama' },
]

/** O catálogo {@code id} do tipo pedido, no primeiro addon ativo que o tenha. */
export function findCatalog(type: string, id: string): { addon: Addon; catalog: Catalog } | undefined {
  for (const a of active()) {
    const c = (a.manifest.catalogs ?? []).find((x) => x.type === type && x.id === id)
    if (c) return { addon: a, catalog: c }
  }
}

/** Uma página (20 títulos, a partir de {@code skip}) de uma fileira. */
export async function rowPage(r: Pick<RowDef, 'type' | 'catalog' | 'genre'>, skip = 0): Promise<MetaPreview[]> {
  const c = findCatalog(r.type, r.catalog)
  if (!c) throw new Error('Instale o addon The Movie Database (aba Addons) para ver o catálogo')
  return catalog(c.addon, c.catalog, undefined, { genre: r.genre, skip })
}

/** Gêneros que o catálogo aceita (para os filtros da busca). */
export function genres(type: Kind): string[] {
  const c = findCatalog(type, 'tmdb.top')
  return c?.catalog.extra?.find((e) => e.name === 'genre')?.options ?? []
}

/** Link do "Ver tudo" de uma fileira. */
export const browseLink = (r: Pick<RowDef, 'type' | 'catalog' | 'genre' | 'title'>) =>
  '/explorar?' + new URLSearchParams({ type: r.type, c: r.catalog, ...(r.genre ? { g: r.genre } : {}), t: r.title }).toString()

/** "2h 49min", "169 min", "45" → minutos. */
export function minutes(runtime?: string | number): number | undefined {
  if (runtime == null) return undefined
  if (typeof runtime === 'number') return runtime || undefined
  const h = /(\d+)\s*h/i.exec(runtime), m = /(\d+)\s*m/i.exec(runtime)
  if (h || m) return (h ? Number(h[1]) * 60 : 0) + (m ? Number(m[1]) : 0) || undefined
  const n = parseInt(runtime, 10)
  return n > 0 ? n : undefined
}
