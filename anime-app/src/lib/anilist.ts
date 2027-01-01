import { meta } from './addons'
import { getJson, httpText, postJson } from './http'

/** Catálogo de anime: AniList (API pública), episódios e ids de outros sites pelo ani.zip, aberturas pelo AniSkip. */

export type Anime = {
  id: number; idMal?: number; title: string; romaji?: string; native?: string
  cover?: string; color?: string; banner?: string; description?: string
  episodes?: number; duration?: number; format?: string; status?: string; season?: string; year?: number
  score?: number; genres: string[]; studio?: string; nextEpisode?: number; nextAiringAt?: number
  relations?: Relation[]
}
export type Relation = { type: string; anime: Anime }

const FIELDS = `id idMal title{romaji english native} coverImage{extraLarge large color} bannerImage episodes duration format status
  season seasonYear averageScore genres nextAiringEpisode{episode airingAt} studios(isMain:true){nodes{name}}`

type Raw = {
  id: number; idMal?: number; title: { romaji?: string; english?: string; native?: string }
  coverImage?: { extraLarge?: string; large?: string; color?: string }; bannerImage?: string; description?: string
  episodes?: number; duration?: number; format?: string; status?: string; season?: string; seasonYear?: number
  averageScore?: number; genres?: string[]; nextAiringEpisode?: { episode: number; airingAt: number }
  studios?: { nodes: { name: string }[] }
  relations?: { edges: { relationType: string; node: Raw & { type?: string } }[] }
}

function map(m: Raw): Anime {
  return {
    id: m.id, idMal: m.idMal ?? undefined, title: m.title.english || m.title.romaji || m.title.native || '?',
    romaji: m.title.romaji, native: m.title.native,
    cover: m.coverImage?.extraLarge || m.coverImage?.large, color: m.coverImage?.color, banner: m.bannerImage ?? undefined,
    description: m.description ? clean(m.description) : undefined,
    episodes: m.episodes ?? undefined, duration: m.duration ?? undefined, format: m.format, status: m.status,
    season: m.season, year: m.seasonYear ?? undefined, score: m.averageScore ? m.averageScore / 10 : undefined,
    genres: m.genres ?? [], studio: m.studios?.nodes?.[0]?.name,
    nextEpisode: m.nextAiringEpisode?.episode, nextAiringAt: m.nextAiringEpisode?.airingAt,
    relations: m.relations?.edges
      .filter((e) => e.node.type === 'ANIME' && ['SEQUEL', 'PREQUEL', 'SIDE_STORY', 'PARENT', 'SPIN_OFF', 'ALTERNATIVE'].includes(e.relationType))
      .map((e) => ({ type: e.relationType, anime: map(e.node) })),
  }
}

/** A AniList manda HTML simples na sinopse. */
function clean(html: string) {
  return html.replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, '').replace(/&quot;/g, '"').replace(/&amp;/g, '&')
    .replace(/&#039;/g, "'").replace(/\n{3,}/g, '\n\n').replace(/\(Source:[^)]*\)\s*$/i, '').trim()
}

async function query<T>(q: string, variables: Record<string, unknown>, ttl = 10 * 60_000): Promise<T> {
  const r = await postJson<{ data?: T; errors?: { message: string }[] }>('https://graphql.anilist.co', { query: q, variables }, ttl, true)
  if (r.errors?.length) throw new Error('AniList: ' + r.errors[0].message)
  return r.data as T
}

type Sort = 'TRENDING_DESC' | 'POPULARITY_DESC' | 'SCORE_DESC' | 'START_DATE_DESC' | 'SEARCH_MATCH'

/** Lista de animes (página de 24). */
export async function list(o: { sort: Sort; search?: string; season?: string; year?: number; genre?: string; status?: string; page?: number; perPage?: number }) {
  const args = ['type:ANIME', 'isAdult:false', 'sort:[$sort]']
  const decl = ['$page:Int', '$per:Int', '$sort:MediaSort']
  const vars: Record<string, unknown> = { page: o.page ?? 1, per: o.perPage ?? 24, sort: o.sort }
  if (o.search) { args.push('search:$q'); decl.push('$q:String'); vars.q = o.search }
  if (o.season) { args.push('season:$season'); decl.push('$season:MediaSeason'); vars.season = o.season }
  if (o.year) { args.push('seasonYear:$year'); decl.push('$year:Int'); vars.year = o.year }
  if (o.genre) { args.push('genre:$genre'); decl.push('$genre:String'); vars.genre = o.genre }
  if (o.status) { args.push('status:$status'); decl.push('$status:MediaStatus'); vars.status = o.status }
  const q = `query(${decl.join(',')}){Page(page:$page,perPage:$per){media(${args.join(',')}){${FIELDS}}}}`
  const d = await query<{ Page: { media: Raw[] } }>(q, vars)
  return d.Page.media.map(map)
}

/** Animes que a comunidade da AniList recomenda a quem gostou de {@code id} (os mais votados primeiro, sem conteúdo adulto). */
export async function recommendations(id: number): Promise<Anime[]> {
  const q = `query($id:Int){Media(id:$id,type:ANIME){recommendations(sort:RATING_DESC,perPage:20){nodes{rating mediaRecommendation{${FIELDS} isAdult}}}}}`
  const d = await query<{ Media: { recommendations: { nodes: { rating?: number; mediaRecommendation?: Raw & { isAdult?: boolean } }[] } } | null }>(q, { id }, 6 * 3600_000)
  return (d.Media?.recommendations.nodes ?? [])
    .filter((n) => (n.rating ?? 0) > 0 && n.mediaRecommendation && !n.mediaRecommendation.isAdult)
    .map((n) => map(n.mediaRecommendation as Raw))
}

export function currentSeason(now = new Date()) {
  const m = now.getMonth()
  const season = m < 3 ? 'WINTER' : m < 6 ? 'SPRING' : m < 9 ? 'SUMMER' : 'FALL'
  return { season, year: now.getFullYear() }
}

export async function details(id: number): Promise<Anime> {
  const q = `query($id:Int){Media(id:$id,type:ANIME){${FIELDS} description(asHtml:false)
    relations{edges{relationType node{${FIELDS} type}}}}}`
  const d = await query<{ Media: Raw }>(q, { id }, 30 * 60_000)
  return map(d.Media)
}

export const GENRES = ['Action', 'Adventure', 'Comedy', 'Drama', 'Fantasy', 'Horror', 'Mahou Shoujo', 'Mecha', 'Music', 'Mystery',
  'Psychological', 'Romance', 'Sci-Fi', 'Slice of Life', 'Sports', 'Supernatural', 'Thriller']

const GENRE_PT: Record<string, string> = {
  Action: 'Ação', Adventure: 'Aventura', Comedy: 'Comédia', Drama: 'Drama', Ecchi: 'Ecchi', Fantasy: 'Fantasia', Horror: 'Terror',
  'Mahou Shoujo': 'Garotas mágicas', Mecha: 'Mecha', Music: 'Música', Mystery: 'Mistério', Psychological: 'Psicológico',
  Romance: 'Romance', 'Sci-Fi': 'Ficção científica', 'Slice of Life': 'Cotidiano', Sports: 'Esportes', Supernatural: 'Sobrenatural',
  Thriller: 'Suspense', Hentai: 'Adulto',
}
export const genrePt = (g: string) => GENRE_PT[g] ?? g

const FORMAT_PT: Record<string, string> = { TV: 'Série', TV_SHORT: 'Curta', MOVIE: 'Filme', SPECIAL: 'Especial', OVA: 'OVA', ONA: 'ONA', MUSIC: 'Clipe' }
export const formatPt = (f?: string) => (f ? FORMAT_PT[f] ?? f : '')
const STATUS_PT: Record<string, string> = { FINISHED: 'Completo', RELEASING: 'Em exibição', NOT_YET_RELEASED: 'Em breve', CANCELLED: 'Cancelado', HIATUS: 'Em pausa' }
export const statusPt = (s?: string) => (s ? STATUS_PT[s] ?? s : '')
const RELATION_PT: Record<string, string> = { SEQUEL: 'Continuação', PREQUEL: 'Anterior', SIDE_STORY: 'História paralela', PARENT: 'Principal', SPIN_OFF: 'Derivado', ALTERNATIVE: 'Versão alternativa' }
export const relationPt = (r: string) => RELATION_PT[r] ?? r

export const isMovie = (a: Anime) => a.format === 'MOVIE'

/** Episódios já lançados: o total, ou até o anterior ao próximo que vai ao ar. */
export function releasedEpisodes(a: Anime) {
  if (a.nextEpisode) return a.nextEpisode - 1
  if (a.status === 'NOT_YET_RELEASED') return 0
  return a.episodes ?? 0
}

// ------------------------------------------------------------------ ani.zip: ids e episódios

export type EpisodeInfo = {
  number: number; title?: string; image?: string; overview?: string; airDate?: string; runtime?: number
  season?: number; episode?: number; absolute?: number
}
export type Mapping = { kitsu?: number; imdb?: string; mal?: number; tmdb?: string; fanart?: string; logo?: string; episodes: Record<number, EpisodeInfo> }

type AniZip = {
  mappings?: { kitsu_id?: number; imdb_id?: string; mal_id?: number; themoviedb_id?: string }
  images?: { coverType: string; url: string }[] | null
  episodes?: Record<string, {
    title?: Record<string, string | null>; image?: string; overview?: string; summary?: string; airdate?: string; airDate?: string
    runtime?: number; length?: number; seasonNumber?: number; episodeNumber?: number; absoluteEpisodeNumber?: number
  }>
}

export async function mapping(anilistId: number): Promise<Mapping> {
  let d: AniZip
  try { d = await getJson<AniZip>('https://api.ani.zip/mappings?anilist_id=' + anilistId, { ttl: 6 * 3600_000, persist: true }) } catch { d = {} }
  const episodes: Record<number, EpisodeInfo> = {}
  for (const [k, e] of Object.entries(d.episodes ?? {})) {
    const n = Number(k)
    if (!Number.isInteger(n) || n < 1) continue   // especiais vêm como "S1", "S2"
    episodes[n] = {
      number: n, title: e.title?.en || e.title?.['x-jat'] || undefined, image: e.image, overview: e.overview || e.summary,
      airDate: e.airDate || e.airdate, runtime: e.runtime || e.length, season: e.seasonNumber, episode: e.episodeNumber, absolute: e.absoluteEpisodeNumber,
    }
  }
  const m = d.mappings ?? {}
  const image = (kind: string, path = '') => d.images?.find((i) => i.coverType === kind && i.url.includes(path))?.url
  return {
    kitsu: m.kitsu_id ?? undefined, imdb: m.imdb_id && /^tt\d+$/.test(m.imdb_id) ? m.imdb_id : undefined,
    mal: m.mal_id ?? undefined, tmdb: m.themoviedb_id ?? undefined, episodes,
    fanart: image('Fanart'), logo: image('Clearlogo', '/clearlogo/'),   // às vezes o "Clearlogo" é um ícone quadrado com fundo
  }
}

/**
 * Ids que os addons entendem para um episódio (ou filme): Kitsu e AniList contam do começo desta entrada; o IMDb usa
 * temporada e episódio da série inteira (uma "Season 2" do AniList é o S02 no IMDb).
 */
export function videoIds(a: Anime, m: Mapping, ep?: number): string[] {
  const ids: string[] = []
  if (isMovie(a) || ep == null) {
    if (m.kitsu) ids.push('kitsu:' + m.kitsu)
    if (m.imdb) ids.push(m.imdb)
    ids.push('anilist:' + a.id)
    if (m.mal) ids.push('mal:' + m.mal)
    return ids
  }
  if (m.kitsu) ids.push(`kitsu:${m.kitsu}:${ep}`)
  const e = m.episodes[ep]
  if (m.imdb && e?.season && e.season > 0 && e.episode && e.episode > 0) ids.push(`${m.imdb}:${e.season}:${e.episode}`)
  ids.push(`anilist:${a.id}:${ep}`)
  if (m.mal) ids.push(`mal:${m.mal}:${ep}`)
  return ids
}

// ------------------------------------------------------------------ AniSkip: abertura e encerramento

export type Skip = { kind: 'op' | 'ed' | 'recap'; start: number; end: number }

export async function skips(mal: number | undefined, ep: number): Promise<Skip[]> {
  if (!mal) return []
  try {
    const d = await getJson<{ found?: boolean; results?: { skipType: string; interval: { startTime: number; endTime: number } }[] }>(
      `https://api.aniskip.com/v2/skip-times/${mal}/${ep}?types[]=op&types[]=ed&types[]=recap&episodeLength=0`, { ttl: 24 * 3600_000, persist: true, timeout: 6000 })
    return (d.results ?? []).filter((r) => r.interval.endTime > r.interval.startTime)
      .map((r) => ({ kind: (r.skipType === 'ed' ? 'ed' : r.skipType === 'recap' ? 'recap' : 'op') as Skip['kind'], start: r.interval.startTime, end: r.interval.endTime }))
  } catch { return [] }
}

// ------------------------------------------------------------------ tradução da sinopse (inglês → português)

/** Em pedaços de até {@code max} letras, cortados no fim das frases. */
function chunks(text: string, max: number): string[] {
  const parts: string[] = []
  let cur = ''
  for (const sentence of text.split(/(?<=[.!?\n])\s+/)) {
    if ((cur + ' ' + sentence).length > max && cur) { parts.push(cur); cur = sentence } else cur = cur ? cur + ' ' + sentence : sentence
  }
  if (cur) parts.push(cur)
  return parts
}

/** Texto traduzido na resposta do Google: [[["frase", "original", …], …], …]. */
export function googleText(body: string): string {
  const d = JSON.parse(body) as [([string | null] | null)[]?]
  const t = (d[0] ?? []).map((s) => s?.[0] ?? '').join('').trim()
  if (!t) throw new Error('Tradução indisponível agora')
  return t
}

export function myMemoryText(body: string): string {
  const t = (JSON.parse(body) as { responseData?: { translatedText?: string } }).responseData?.translatedText
  if (!t || /MYMEMORY WARNING|QUERY LENGTH LIMIT/i.test(t)) throw new Error('Tradução indisponível agora')
  return t
}

async function google(text: string) {
  const out: string[] = []
  for (const p of chunks(text, 1800).slice(0, 4)) out.push(googleText(await httpText('https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=pt&dt=t&q=' + encodeURIComponent(p), { timeout: 10000 })))
  return out.join(' ')
}

async function myMemory(text: string) {
  const out: string[] = []
  for (const p of chunks(text, 450).slice(0, 6)) out.push(myMemoryText(await httpText('https://api.mymemory.translated.net/get?langpair=en%7Cpt-BR&q=' + encodeURIComponent(p), { timeout: 10000 })))
  return out.join(' ')
}

/** Sinopse oficial em português do TMDB, se houver um addon dele instalado (o ani.zip liga o anime a ele). */
async function tmdbSynopsis(a: Anime): Promise<string> {
  const id = (await mapping(a.id)).tmdb
  const text = id ? (await meta(a.format === 'MOVIE' ? 'movie' : 'series', 'tmdb:' + id)).description?.trim() : ''
  if (!text) throw new Error('Sem sinopse em português')
  return text
}

/**
 * Sinopse em português, guardada no aparelho: como no app da TV, traduz pelo Google (sem cota diária), depois pelo
 * MyMemory (cota pequena por dia) e, se os dois falharem, usa a oficial do TMDB.
 */
export async function synopsisPt(a: Anime): Promise<string> {
  const key = 'pt:anilist:' + a.id
  const saved = localStorage.getItem(key)
  if (saved) return saved
  const text = a.description ?? ''
  for (const from of [() => google(text), () => myMemory(text), () => tmdbSynopsis(a)]) {
    try {
      const result = await from()
      try { localStorage.setItem(key, result) } catch { /* sem espaço: traduz de novo na próxima */ }
      return result
    } catch { /* o próximo */ }
  }
  throw new Error('Tradução indisponível agora')
}
