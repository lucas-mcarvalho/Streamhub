import { getJson } from './http'
import { load, save } from './store'

/**
 * Addons no protocolo do Stremio (o mesmo do Nuvio): cada um é um servidor com um manifest.json que diz o que oferece
 * (catálogos, fontes de vídeo, legendas) e para quais ids. O app consulta todos em paralelo, direto do celular.
 */

type Resource = string | { name: string; types?: string[]; idPrefixes?: string[] }
export type Catalog = { type: string; id: string; name?: string; extra?: { name: string; isRequired?: boolean; options?: string[] }[]; extraSupported?: string[] }
export type Manifest = {
  id: string; name: string; version?: string; description?: string; logo?: string; types: string[]
  resources: Resource[]; idPrefixes?: string[]; catalogs?: Catalog[]
  behaviorHints?: { configurable?: boolean; configurationRequired?: boolean; adult?: boolean }
}
export type Addon = { url: string; manifest: Manifest; enabled: boolean }

const KEY = 'filmes.addons.v1'
export const ADDONS_KEY = KEY

export type Suggestion = {
  id: string; url: string; name: string; why: string; kind: 'fontes' | 'torrent' | 'catálogo' | 'legendas'
  /** addon que pede um token gerado no site dele (o app gera um por aparelho) */
  token?: string
}

/** TMDB com a configuração em português (títulos, sinopses e episódios em PT-BR). */
export const TMDB_URL = 'https://tmdb.elfhosted.com/%7B%22language%22%3A%22pt-BR%22%7D/manifest.json'
/** Torrentio para filmes e séries: sites internacionais e os brasileiros (Comando, BluDV, Mico-Leão), sem cópias de cinema. */
export const TORRENTIO_URL = 'https://torrentio.strem.fun/providers=yts,eztv,rarbg,1337x,thepiratebay,kickasstorrents,torrentgalaxy,magnetdl,comando,bludv,micoleaodublado%7Clanguage=portuguese%7Csort=qualitysize%7Cqualityfilter=480p,other,scr,cam,unknown/manifest.json'

/** Sugestões para filmes e séries: catálogo em português, torrents (com os sites brasileiros) e legendas. Todas vêm instaladas. */
export const SUGGESTED: Suggestion[] = [
  { id: 'tmdb-addon', url: TMDB_URL, name: 'The Movie Database', why: 'Catálogo de filmes e séries em português: em alta, populares, lançamentos, gêneros, temporadas e episódios.', kind: 'catálogo' },
  { id: 'com.stremio.torrentio.addon', url: TORRENTIO_URL, name: 'Torrentio', why: 'Filmes e séries em até 4K, inclusive dublados dos sites brasileiros (Comando, BluDV, Mico-Leão).', kind: 'torrent' },
  { id: 'org.stremio.opensubtitlesv3', url: 'https://opensubtitles-v3.strem.io/manifest.json', name: 'OpenSubtitles', why: 'Legendas em português para quase tudo: o player escolhe PT-BR sozinho.', kind: 'legendas' },
]

/** Já instalado? Pelo id do addon (o Nyaa Anime BR tem um link diferente em cada aparelho, por causa do token). */
export const hasSuggestion = (list: Addon[], s: Suggestion) => list.some((a) => a.url === s.url || a.manifest.id === s.id)

/** Instala uma sugestão; a que pede token ganha um (o servidor dela pode levar até 1 min para acordar). */
export async function installSuggestion(s: Suggestion): Promise<Addon> {
  let url = s.url
  if (s.token) {
    const r = await getJson<{ token?: string }>(s.token, { method: 'POST', body: '{}', headers: { 'Content-Type': 'application/json' }, timeout: 90000 })
    if (!r.token || !/^[\w-]{8,}$/.test(r.token)) throw new Error('O addon não gerou o token: tente de novo')
    url = url.replace(/\/manifest\.json$/, `/${r.token}/manifest.json`)
  }
  return verify(url)
}

export function installed(): Addon[] { return load<Addon[]>(KEY, []) }
export function saveAddons(list: Addon[]) { save(KEY, list) }

/** Sugestões já oferecidas a este aparelho: as novas de cada versão entram sozinhas, as removidas não voltam. */
export const OFFERED = 'filmes.addons.offered'
/** (no app de anime, as que vinham antes de a lista acima existir; aqui, nenhuma) */
const OFFERED_IN_06: string[] = []

/**
 * Na abertura: instala as sugestões ainda não oferecidas (na primeira vez, todas). Quem não responder agora é
 * tentado de novo na próxima abertura.
 */
let installing: Promise<void> | null = null
export function installDefaults() {
  installing ??= runInstallDefaults().finally(() => { installing = null })
  return installing
}

async function runInstallDefaults() {
  const first = localStorage.getItem(KEY) == null
  const offered = new Set(load<string[]>(OFFERED, first ? [] : OFFERED_IN_06))
  if (first) save(KEY, [])
  for (const s of SUGGESTED) if (hasSuggestion(installed(), s)) offered.add(s.id)
  const todo = SUGGESTED.filter((s) => !offered.has(s.id))
  if (todo.length) {
    const got = await Promise.all(todo.map((s) => installSuggestion(s).then((a) => ({ s, a })).catch(() => null)))
    const now = installed()
    const add = got.filter((x): x is { s: Suggestion; a: Addon } => !!x && !hasSuggestion(now, x.s))
    for (const x of got) if (x) offered.add(x.s.id)
    // na ordem das sugestões (links diretos antes dos torrents)
    if (add.length) saveAddons(first ? add.map((x) => x.a) : [...now, ...add.map((x) => x.a)])
  }
  await installBundled(offered)
  save(OFFERED, [...offered])
}

/**
 * Addons pessoais embutidos no APK (filmes-app/personal-addons.json, gerado por scripts/export-personal-addons.sh e fora do
 * git). Entram no pacote do app na hora do build; sem o arquivo, não há nenhum.
 */
type Bundled = { name: string; manifestId?: string; url: string; enabled?: boolean; position?: number }
let BUNDLED: Record<string, string> = {}
try {
  BUNDLED = import.meta.glob('../../personal-addons.json', { eager: true, query: '?raw', import: 'default' }) as Record<string, string>
} catch { /* fora do Vite (testes no Node) não existe import.meta.glob */ }
function bundled(): Bundled[] {
  const raw = Object.values(BUNDLED)[0]
  if (!raw) return []
  try { return (JSON.parse(raw) as Bundled[]).filter((b) => b && b.url).sort((x, y) => (x.position ?? 0) - (y.position ?? 0)) } catch { return [] }
}

/** Instala os embutidos que ainda não foram oferecidos a este aparelho (os que a pessoa remover não voltam). */
async function installBundled(offered: Set<string>) {
  const todo = bundled().filter((b) => !offered.has('web:' + (b.manifestId ?? b.name)))
  if (!todo.length) return
  const got = await Promise.all(todo.map((b) => verify(b.url).then((a) => ({ b, a: { ...a, enabled: b.enabled !== false } })).catch(() => null)))
  const now = installed()
  const add: Addon[] = []
  for (const x of got) {
    if (!x) continue
    offered.add('web:' + (x.b.manifestId ?? x.b.name))
    // só o link conta como repetido: o Torrentio TB (TorBox) tem o mesmo id do Torrentio que já vem instalado, e os dois valem
    if (!now.some((n) => n.url === x.a.url) && !add.some((n) => n.url === x.a.url)) add.push(x.a)
  }
  if (add.length) saveAddons([...now, ...add])
}

/**
 * Backup: addons com link pessoal não vão no arquivo. Devolve a marca (em {@link OFFERED}) dos que o app sabe instalar de
 * novo sozinho (os que geram um token por aparelho e os embutidos no APK), ou null para os que a pessoa precisa adicionar.
 */
export function reinstalls(a: { id: string; name: string }): string | null {
  const b = bundled().find((x) => x.manifestId === a.id && x.name === a.name) ?? bundled().find((x) => x.manifestId === a.id)
  if (b) return 'web:' + (b.manifestId ?? b.name)
  return SUGGESTED.find((s) => s.token && s.id === a.id)?.id ?? null
}

/** Endereço base: o do manifest sem "/manifest.json". Aceita stremio:// e links sem o /manifest.json. */
export function normalize(raw: string) {
  let u = raw.trim().replace(/^stremio:\/\//i, 'https://')
  if (!/^https?:\/\//i.test(u)) throw new Error('Cole o link do addon (https://… ou stremio://…)')
  u = u.replace(/[?#].*$/, '')
  if (!u.endsWith('/manifest.json')) u = u.replace(/\/+$/, '') + '/manifest.json'
  return u
}
const base = (a: Addon) => a.url.replace(/\/manifest\.json$/, '')

export async function verify(raw: string): Promise<Addon> {
  const url = normalize(raw)
  const m = await getJson<Manifest>(url, { timeout: 20000 })
  if (!m || typeof m.id !== 'string' || typeof m.name !== 'string' || !Array.isArray(m.resources)) throw new Error('Isso não é o manifest de um addon')
  if (m.behaviorHints?.configurationRequired) throw new Error('Este addon precisa ser configurado no site dele: abra a página de configuração e cole aqui o link gerado')
  return { url, manifest: { ...m, types: m.types ?? [] }, enabled: true }
}

/** Do que o addon é capaz, em português, para a lista. */
export function abilities(a: Addon) {
  const names = a.manifest.resources.map((r) => (typeof r === 'string' ? r : r.name))
  const out: string[] = []
  if (names.includes('stream')) out.push('Fontes')
  if (names.includes('catalog') || (a.manifest.catalogs?.length ?? 0) > 0) out.push('Catálogos')
  if (names.includes('meta')) out.push('Detalhes')
  if (names.includes('subtitles')) out.push('Legendas')
  return out
}

/** O addon atende {@code resource} para este tipo e id? Devolve o tipo a usar. */
function supports(a: Addon, resource: string, types: string[], id: string): string | null {
  for (const r of a.manifest.resources) {
    const name = typeof r === 'string' ? r : r.name
    if (name !== resource) continue
    const rTypes = (typeof r === 'object' && r.types) || a.manifest.types
    const prefixes = (typeof r === 'object' && r.idPrefixes) || a.manifest.idPrefixes
    if (prefixes?.length && !prefixes.some((p) => id.startsWith(p))) continue
    const t = types.find((x) => rTypes.includes(x))
    if (t) return t
  }
  return null
}

/** O primeiro id da lista que o addon aceita (cada addon entende uns: Kitsu, IMDb, AniList…). */
export function pick(a: Addon, resource: string, types: string[], ids: string[]): { type: string; id: string } | null {
  for (const id of ids) {
    const t = supports(a, resource, types, id)
    if (t) return { type: t, id }
  }
  return null
}

export function resourceUrl(a: Addon, resource: string, type: string, id: string, extra?: string) {
  // ids com ":" (kitsu:123:4) vão sem codificar os dois-pontos, como os addons esperam
  const safe = encodeURIComponent(id).replace(/%3A/gi, ':')
  return `${base(a)}/${resource}/${type}/${safe}${extra ? '/' + extra : ''}.json`
}

export const active = () => installed().filter((a) => a.enabled)
export const streamAddons = () => active().filter((a) => a.manifest.resources.some((r) => (typeof r === 'string' ? r : r.name) === 'stream'))

// ------------------------------------------------------------------ fontes

export type Source = {
  key: string; addon: string; addonUrl: string; kind: 'HTTP' | 'TORRENT' | 'EXTERNAL'
  name: string; description: string; url?: string; headers: Record<string, string>; filename?: string
  resolution: number; sizeBytes?: number; seeders?: number; ptbr: boolean; dub: boolean; hdr?: string; codec?: string
  /** o addon lista os idiomas do lançamento e nenhum é português: não há legenda PT-BR embutida */
  noPtbr?: boolean
  subtitles: { url: string; lang: string }[]
  /** torrent: hash, arquivo indicado pelo addon e trackers extras */
  infoHash?: string; fileIdx?: number; trackers?: string[]; magnet?: string
}

type RawStream = {
  url?: string; ytId?: string; infoHash?: string; fileIdx?: number; externalUrl?: string; name?: string; title?: string; description?: string
  subtitles?: { url?: string; lang?: string }[]; sources?: string[]
  behaviorHints?: { filename?: string; videoSize?: number; proxyHeaders?: { request?: Record<string, string> }; notWebReady?: boolean }
}

const SIZE = /(?:💾|📦)?\s*(\d+(?:[.,]\d+)?)\s*(TB|GB|MB|TiB|GiB|MiB)\b(?!\s*\/\s*s)/gi
const SEEDERS = /(?:👤|🌱|⬆️?|👥)\s*(\d+)|\bseed(?:er)?s?\s*[:=]?\s*(\d+)/i
// 🇵🇹: bandeira que o Torrentio usa para português (nos animes da Crunchyroll, a legenda PT-BR embutida)
const PT_BR = /pt[-_. ]?br|por[-_. ]?br|portugu[eê]s|portuguese|brazil|brasil|🇧🇷|🇵🇹|\blegendado\b|\bdublado\b|\bpob\b|\bleg\b|\bdub\b/i

/** Bandeiras de idioma (o Torrentio lista as do lançamento: áudio e legendas embutidas). */
const FLAGS = /\p{RI}\p{RI}/u

// Áudio em português, igual ao StreamHub da web (ReleaseParser): "dublado", "nacional"; o "DUAL" dos sites
// brasileiros é português + inglês; o de outros lugares costuma ser outro par de idiomas.
const PT_AUDIO = /dublad[oa]|dublagem|\bnacional\b|[áa]udio:?\s*(pt|portugu)|🌎\s*portugu/i
const BR_SITE = /\bcomando\b|\bbludv\b|mico.?le[aã]o|🇧🇷/i
const OTHER_DUAL = /hindi|tamil|telugu|turk|\bita\b|\brus\b|\bukr\b|\bjap(anese)?\b|\bjpn\b|\bkor(ean)?\b|\blat(ino|am)?\b|castellano|espa[ñn]ol|spanish|\bcr\b|crunchyroll|funimation|hidive|(eng(lish)?|ger(man)?|spa(nish)?|fre(nch)?).?dub|(^|\s)\[[^\]]+\]\s+\S/i
const MULTI_SUB = /multi.?subs?|multiple.?sub(title)?s?|\bm-?subs?\b/i

/** O lançamento tem áudio em português? Exportada para os testes. */
export function portugueseAudio(t: string) {
  if (PT_AUDIO.test(t)) return true
  const multiSub = MULTI_SUB.test(t)
  const subOnly = /legendad|\bleg\b/i.test(t) && !/\bdual\b/i.test(t)
  if (!multiSub && !subOnly && /pt-?br(?!.?(sub|leg))|portuguese(?!.?sub)/i.test(t)) return true
  if (!/\bdual\b/i.test(t)) return false
  if (BR_SITE.test(t)) return true
  // o Torrentio ("⚙️ Site") sempre marca 🇵🇹 quando o lançamento é em português
  const otherFlags = (FLAGS.test(t) || t.includes('⚙️')) && !t.includes('🇵🇹')
  return !multiSub && !otherFlags && !OTHER_DUAL.test(t)
}

export function resolutionOf(text: string) {
  if (/2160p|\b4k\b|\buhd\b/i.test(text)) return 2160
  if (/1440p|\b2k\b/i.test(text)) return 1440
  if (/1080[pi]|\bfhd\b|full\s?hd/i.test(text)) return 1080
  if (/720p|\bhd\b/i.test(text)) return 720
  if (/576p|540p|480p|\bsd\b/i.test(text)) return 480
  if (/360p|240p/i.test(text)) return 360
  return 0
}

function sizeOf(text: string): number | undefined {
  for (const m of text.matchAll(SIZE)) {
    const n = Number(m[1].replace(',', '.'))
    const mult = m[2][0].toUpperCase() === 'T' ? 1024 ** 4 : m[2][0].toUpperCase() === 'G' ? 1024 ** 3 : 1024 ** 2
    const bytes = n * mult
    if (bytes >= 5 * 1024 ** 2) return bytes   // o primeiro tamanho é o do arquivo; "5 MB/s" e bitrates não contam
  }
}

/** Nome do arquivo no texto da fonte ("🎬 [SubsPlease] Show - 01 (1080p).mkv"): para achar a legenda da mesma versão. */
function torrentFilename(text: string) {
  const line = text.split('\n')[0].replace(/^[^\p{L}\p{N}[(]+/u, '').trim()
  return /\.(mkv|mp4|avi|webm)$/i.test(line) ? line : undefined
}

export function parseStream(s: RawStream, a: Addon): Source | null {
  if (!s || s.ytId) return null
  const text = [s.name, s.title, s.description, s.behaviorHints?.filename].filter(Boolean).join('\n')
  let kind: Source['kind']
  if (s.url && /^https?:\/\//i.test(s.url)) kind = 'HTTP'
  else if (s.infoHash || s.url?.startsWith('magnet:')) kind = 'TORRENT'
  else if (s.externalUrl) kind = 'EXTERNAL'
  else return null
  const seed = text.match(SEEDERS)
  const codec = /\b(x265|h\.?265|hevc)\b/i.test(text) ? 'HEVC' : /\bav1\b/i.test(text) ? 'AV1' : /\b(x264|h\.?264|avc)\b/i.test(text) ? 'H.264' : undefined
  const hdr = /\b(DV|DoVi|Dolby[ .]?Vision)\b/i.test(text) ? 'Dolby Vision' : /\bHDR10\+?|\bHDR\b/i.test(text) ? 'HDR' : undefined
  const desc = (s.title ?? s.description ?? '').trim()
  return {
    key: a.url + '|' + (s.url ?? s.infoHash ?? s.externalUrl) + '|' + (s.fileIdx ?? ''),
    addon: a.manifest.name, addonUrl: a.url, kind, name: (s.name ?? a.manifest.name).replace(/\n/g, ' '), description: desc,
    url: kind === 'HTTP' ? s.url : kind === 'EXTERNAL' ? s.externalUrl : undefined,
    headers: s.behaviorHints?.proxyHeaders?.request ?? {}, filename: s.behaviorHints?.filename,
    resolution: resolutionOf(text), sizeBytes: s.behaviorHints?.videoSize || sizeOf(text),
    seeders: seed ? Number(seed[1] ?? seed[2]) : undefined, ptbr: PT_BR.test(text) || portugueseAudio(text), noPtbr: !PT_BR.test(text) && FLAGS.test(text), dub: portugueseAudio(text),
    hdr, codec,
    subtitles: (s.subtitles ?? []).filter((x): x is { url: string; lang: string } => !!x.url).map((x) => ({ url: x.url, lang: x.lang ?? '' })),
    ...(kind === 'TORRENT' ? {
      infoHash: s.infoHash?.toLowerCase(), fileIdx: typeof s.fileIdx === 'number' ? s.fileIdx : undefined,
      magnet: s.url?.startsWith('magnet:') ? s.url : undefined,
      trackers: (s.sources ?? []).filter((x) => x.startsWith('tracker:')).map((x) => x.slice(8).trim()),
      filename: s.behaviorHints?.filename ?? torrentFilename(s.title ?? s.description ?? ''),
    } : {}),
  }
}

export type AddonResult = { addon: Addon; sources: Source[]; error?: string; skipped?: boolean }

/** Fontes de um addon para o vídeo (tipos e ids em ordem de preferência). */
export async function streamsFrom(a: Addon, types: string[], ids: string[]): Promise<AddonResult> {
  const chosen = pick(a, 'stream', types, ids)
  if (!chosen) return { addon: a, sources: [], skipped: true }
  try {
    const d = await getJson<{ streams?: RawStream[] }>(resourceUrl(a, 'stream', chosen.type, chosen.id), { ttl: 10 * 60_000, timeout: 30000 })
    return { addon: a, sources: (d.streams ?? []).map((s) => parseStream(s, a)).filter((s): s is Source => !!s) }
  } catch (e) {
    return { addon: a, sources: [], error: (e as Error).message }
  }
}

/**
 * O que se sabe do vídeo para achar as fontes: ids (em ordem de preferência) e, para a ponte, nomes, ano e a posição
 * do episódio na série inteira (temporada/episódio e número absoluto, do ani.zip).
 */
export type Lookup = {
  types: string[]; ids: string[]; titles?: string[]; year?: number; episode?: number
  season?: number; seasonEpisode?: number; absolute?: number
}

const norm = (t: string) => t.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '')
  .replace(/\((dublado|legendado|dub|leg)\)/g, '').replace(/[^a-z0-9]+/g, ' ').trim()

/** Nome sem a temporada ("Black Clover 2nd Season" → "black clover"), para sites que juntam as temporadas num título só. */
export const baseTitle = (t: string) => norm(t)
  .replace(/\b(season|temporada|part|parte|cour)\s*\d+\b/g, '')
  .replace(/\b\d+(st|nd|rd|th)\s*(season|part|cour)\b/g, '')
  .replace(/\b(ii|iii|iv)\b$/g, '').replace(/\s+/g, ' ').trim()

/**
 * Ponte para addons que só entendem os próprios ids (ex.: AnimesFHD, "afhd:…"): procura o anime no catálogo do addon
 * pelo nome e, numa série, o episódio. Aceita o título exato (com o ano perto) ou o nome-base da série, quando o site
 * guarda todas as temporadas num título só; aí o episódio é achado pela temporada e número na série.
 * Devolve os ids do addon (versões legendada e dublada).
 */
export async function bridge(a: Addon, q: Lookup): Promise<{ type: string; id: string }[]> {
  const movie = q.episode == null
  const cats = (a.manifest.catalogs ?? []).filter((c) => searchable(c) && (movie ? c.type === 'movie' : c.type !== 'movie'))
  const titles = [...new Set((q.titles ?? []).filter(Boolean))]
  const exact = new Set(titles.map(norm).filter((n) => n.length >= 2))
  const bases = new Set(movie ? [] : titles.map(baseTitle).filter((n) => n.length >= 2 && !exact.has(n)))
  if (!cats.length || !exact.size) return []
  const found = new Map<string, { m: MetaPreview; exact: boolean }>()
  const queries = [...new Set([...titles.slice(0, 2), ...[...bases].slice(0, 1)])]
  for (const title of queries) {
    const lists = await Promise.all(cats.map((c) => catalog(a, c, title).catch(() => [] as MetaPreview[])))
    for (const m of lists.flat()) {
      const n = norm(m.name)
      const year = parseInt(m.releaseInfo ?? '', 10)
      if (exact.has(n) && (!q.year || !year || Math.abs(year - q.year) <= 1)) found.set(m.id, { m, exact: true })
      else if (bases.has(n) && !found.has(m.id)) found.set(m.id, { m, exact: false })
    }
    if ([...found.values()].some((f) => f.exact)) break
  }
  // com título exato, os de nome-base ficam de fora
  const all = [...found.values()]
  const matches = (all.some((f) => f.exact) ? all.filter((f) => f.exact) : all).slice(0, 3)
  if (movie) return matches.map(({ m }) => ({ type: m.type, id: m.id }))
  const out: { type: string; id: string }[] = []
  await Promise.all(matches.map(async ({ m, exact: isExact }) => {
    try {
      const d = await getJson<{ meta?: Meta }>(resourceUrl(a, 'meta', m.type, m.id), { ttl: 6 * 3600_000, persist: true, timeout: 20000 })
      const v = episodeIn(d.meta?.videos ?? [], q, isExact)
      if (v) out.push({ type: m.type, id: v.id })
    } catch { /* sem detalhes: fica de fora */ }
  }))
  return out
}

/** O episódio certo na lista do addon. Exportada para os testes. */
export function episodeIn(videos: MetaVideo[], q: Lookup, exact: boolean): MetaVideo | undefined {
  const vids = videos.filter((v) => (v.season ?? 1) > 0)
    .sort((x, y) => (x.season ?? 1) - (y.season ?? 1) || (x.episode ?? 0) - (y.episode ?? 0))
  const seasons = new Set(vids.map((v) => v.season ?? 1))
  // 1) temporada e episódio da série (ex.: Black Clover T2E1)
  if (q.season && q.seasonEpisode && seasons.size > 1) {
    const v = vids.find((x) => (x.season ?? 1) === q.season && x.episode === q.seasonEpisode)
    if (v) return v
  }
  if (exact) return seasons.size <= 1 ? vids.find((x) => x.episode === q.episode) : vids[q.episode! - 1]
  // 2) título com todas as temporadas numeradas em sequência: pelo número absoluto
  if (q.absolute && seasons.size <= 1) return vids.find((x) => x.episode === q.absolute)
  return undefined
}

/** Fontes de um addon: pelos ids que ele entende ou, se não entender nenhum, pela ponte de nome. */
export async function streamsFor(a: Addon, q: Lookup): Promise<AddonResult> {
  const hasStreams = a.manifest.resources.some((r) => (typeof r === 'string' ? r : r.name) === 'stream')
  if (!hasStreams || pick(a, 'stream', q.types, q.ids) || !q.titles?.length) return streamsFrom(a, q.types, q.ids)
  let ids: { type: string; id: string }[]
  try { ids = await bridge(a, q) } catch (e) { return { addon: a, sources: [], error: (e as Error).message } }
  if (!ids.length) return { addon: a, sources: [], skipped: true }
  const results = await Promise.all(ids.map((x) => streamsFrom(a, [x.type], [x.id])))
  const sources = results.flatMap((r) => r.sources)
  return { addon: a, sources, error: sources.length ? undefined : results.find((r) => r.error)?.error }
}

/**
 * Ordem recomendada: qualidade, PT-BR, fontes que começam rápido; reprovadas no teste vão para o fim. Torrent toca
 * no app, mas depende de quem compartilha: com muitos participantes fica logo atrás dos links diretos.
 */
/**
 * Nota da fonte para a ordem recomendada. {@code instant}: torrent que já está pronto no TorBox (toca por link direto,
 * como uma fonte HTTP, e um pouco à frente delas: o link do TorBox é rápido e estável).
 */
export function score(s: Source, verdict?: string, instant = false, preferDub = true) {
  const torrent = s.kind === 'TORRENT'
  // no celular, 1080p é o ponto certo: 4K conta como um pouco menos (arquivo enorme, HEVC 10-bit pesado) e Dolby
  // Vision menos ainda (sem suporte no aparelho, a imagem sai com cores erradas); remux de 20 GB+ também fica atrás
  let v = Math.min(s.resolution, 1080) / 10
  if (s.resolution >= 2160) v -= 8
  if (s.hdr === 'Dolby Vision') v -= 10
  if ((s.sizeBytes ?? 0) > 20 * 1024 ** 3) v -= 5
  if (s.ptbr) v += torrent && !instant ? 70 : 40
  // dublado (áudio em português) à frente para quem prefere; legendado à frente para quem não
  if (s.dub) v += preferDub ? 60 : 0
  else if (s.ptbr) v += preferDub ? 0 : 10
  if (s.kind === 'HTTP') v += 300
  if (torrent && instant) v += 310
  else if (torrent) v += s.seeders == null ? 150 : s.seeders >= 50 ? 280 : s.seeders >= 15 ? 250 : s.seeders >= 5 ? 180 : 20
  if (s.noPtbr) v -= 30   // sem legenda em português embutida: fica atrás das que têm
  if (verdict === 'ESTAVEL') v += 25
  if (verdict === 'INSTAVEL') v -= 120
  if (verdict === 'OFFLINE') v -= 1000
  return v
}

// ------------------------------------------------------------------ catálogos, detalhes e legendas dos addons

export type MetaPreview = { id: string; type: string; name: string; poster?: string; background?: string; description?: string; releaseInfo?: string; imdbRating?: string; genres?: string[]; genre?: string[] }
export type MetaVideo = { id: string; title?: string; name?: string; season?: number; episode?: number; released?: string; thumbnail?: string; overview?: string }
export type Meta = MetaPreview & { director?: string[]; cast?: string[]; videos?: MetaVideo[]; runtime?: string; logo?: string; imdb_id?: string; ageRating?: string; status?: string }

export function catalogs(): { addon: Addon; catalog: Catalog }[] {
  const out: { addon: Addon; catalog: Catalog }[] = []
  for (const a of active()) {
    for (const c of a.manifest.catalogs ?? []) {
      const required = (c.extra ?? []).filter((e) => e.isRequired).map((e) => e.name)
      if (required.length === 0) out.push({ addon: a, catalog: c })
    }
  }
  return out
}

export const searchable = (c: Catalog) => (c.extra ?? []).some((e) => e.name === 'search') || (c.extraSupported ?? []).includes('search')

/** Catálogos que fazem busca, inclusive os que só servem para isso (exigem o termo, como o "tmdb.search"). */
export function searchCatalogs(): { addon: Addon; catalog: Catalog }[] {
  return active().flatMap((addon) => (addon.manifest.catalogs ?? [])
    .filter((c) => searchable(c) && (c.extra ?? []).every((e) => !e.isRequired || e.name === 'search'))
    .map((c) => ({ addon, catalog: c })))
}

export async function catalog(a: Addon, c: Catalog, search?: string, opts: { genre?: string; skip?: number } = {}): Promise<MetaPreview[]> {
  const parts = [search ? 'search=' + encodeURIComponent(search) : '', opts.genre ? 'genre=' + encodeURIComponent(opts.genre) : '', opts.skip ? 'skip=' + opts.skip : ''].filter(Boolean)
  const extra = parts.length ? parts.join('&') : undefined
  const d = await getJson<{ metas?: MetaPreview[] }>(resourceUrl(a, 'catalog', c.type, c.id, extra), { ttl: 15 * 60_000, persist: !search, timeout: 20000 })
  return (d.metas ?? []).filter((m) => m && m.id && m.name)
}

export async function meta(type: string, id: string): Promise<Meta & { addon: string }> {
  let last: Error | null = null
  for (const a of active()) {
    const chosen = pick(a, 'meta', [type], [id])
    if (!chosen) continue
    try {
      const d = await getJson<{ meta?: Meta }>(resourceUrl(a, 'meta', chosen.type, id), { ttl: 30 * 60_000, timeout: 20000 })
      if (d.meta) return { ...d.meta, addon: a.manifest.name }
    } catch (e) { last = e as Error }
  }
  throw last ?? new Error('Nenhum addon instalado tem os detalhes deste título')
}

export type Subtitle = { url: string; lang: string; label: string; sameRelease?: boolean }
const LANG: Record<string, string> = { pob: 'Português (Brasil)', 'pt-br': 'Português (Brasil)', ptbr: 'Português (Brasil)', pb: 'Português (Brasil)', por: 'Português', pt: 'Português', eng: 'Inglês', en: 'Inglês', spa: 'Espanhol', es: 'Espanhol' }
export const isBr = (lang: string) => /^(pob|pt-br|pt_br|ptbr|pb)$/i.test(lang)
const isPt = (lang: string) => isBr(lang) || /^(por|pt)$/i.test(lang)

const RELEASE_TOKEN = /^(2160p|1080p|720p|480p|webdl|webrip|web|hdtv|bluray|bdrip|brrip|remux|x264|x265|h264|h265|hevc|avc|amzn|nf|cr|dsnp|hmax|atvp)$/
const stripExt = (n: string) => n.toLowerCase().replace(/\.(mkv|mp4|avi|m4v|webm|srt|ass|ssa|vtt|sub)$/, '').replace(/\.(hi|pb|pt|br|por|pt-br)$/, '')

/** Grupo do release: "[SubsPlease] Show - 01" ou "Show.S01E01.1080p-GROUP". */
export function releaseGroup(name: string) {
  const n = stripExt(name)
  const m = /^\[([^\]]+)\]/.exec(n)
  if (m) return m[1]
  const dash = n.lastIndexOf('-')
  if (dash > 0 && dash < n.length - 1) {
    const g = n.slice(dash + 1).replace(/[[\]() ].*$/, '')
    if (/^[a-z0-9]{2,15}$/.test(g)) return g
  }
  return undefined
}

/** Quanto o release da legenda combina com o do vídeo (igual ao servidor): mesmo grupo vale 3; resolução, fonte e codec, 1 cada. */
export function similarity(video: string, release?: string) {
  if (!release) return 0
  const v = stripExt(video), r = stripExt(release)
  let score = 0
  const gv = releaseGroup(v), gr = releaseGroup(r)
  if (gv && gv === gr) score += 3
  const vt = new Set(v.replace('web-dl', 'webdl').replace(/h\.26/g, 'h26').split(/[^a-z0-9]+/))
  for (const t of new Set(r.replace('web-dl', 'webdl').replace(/h\.26/g, 'h26').split(/[^a-z0-9]+/))) if (RELEASE_TOKEN.test(t) && vt.has(t)) score++
  return score
}

/** O que se sabe do arquivo de vídeo para achar a legenda feita para ele (hash do OpenSubtitles e nome). */
export type VideoFile = { filename?: string; videoHash?: string; videoSize?: number }

/** Parte "extra" do pedido de legendas no protocolo dos addons (videoHash, videoSize, filename). */
export function subtitleExtra(f?: VideoFile) {
  const parts: string[] = []
  if (f?.videoHash) parts.push('videoHash=' + encodeURIComponent(f.videoHash))
  if (f?.videoHash && f.videoSize) parts.push('videoSize=' + f.videoSize)
  if (f?.filename) parts.push('filename=' + encodeURIComponent(f.filename))
  return parts.length ? parts.join('&') : undefined
}

type Found = { url: string; lang: string; from: string; release?: string; order: number }

/** Ordena como a web: PT-BR, depois PT, depois inglês; dentro de cada um, as feitas para a mesma versão do vídeo. */
export function rankSubtitles(found: Found[], filename?: string): Subtitle[] {
  const rank = (l: string) => (isBr(l) ? 0 : isPt(l) ? 1 : /^(eng|en)$/i.test(l) ? 2 : 3)
  const seen = new Set<string>()
  const counts = new Map<string, number>()
  return found
    .filter((s) => rank(s.lang) < 3 && !seen.has(s.url) && seen.add(s.url))
    .map((s) => ({ s, sim: filename ? similarity(filename, s.release) : 0 }))
    .sort((a, b) => rank(a.s.lang) - rank(b.s.lang) || b.sim - a.sim || a.s.order - b.s.order)
    .filter(({ s }) => { const n = (counts.get(s.lang) ?? 0) + 1; counts.set(s.lang, n); return rank(s.lang) < 2 ? n <= 12 : n <= 3 })
    .map(({ s, sim }) => {
      const same = !!filename && sim >= 3
      return {
        url: s.url, lang: isBr(s.lang) ? 'pt-BR' : isPt(s.lang) ? 'pt' : 'en', sameRelease: same || undefined,
        label: `${LANG[s.lang.toLowerCase()] ?? s.lang} · ${s.from}${same ? ' · mesma versão' : ''}`,
      }
    })
}

/**
 * Legendas em português (PT-BR primeiro) e algumas em inglês, dos addons de legenda e da própria fonte. Com o arquivo
 * conhecido (nome e hash), os addons acham a legenda feita para ele, que já vem no tempo certo.
 */
export async function subtitles(types: string[], ids: string[], source?: Source, file?: VideoFile): Promise<Subtitle[]> {
  let order = 0
  const found: Found[] = (source?.subtitles ?? []).map((s) => ({ ...s, from: source!.addon, order: order++ }))
  const f: VideoFile = { filename: file?.filename ?? source?.filename, videoHash: file?.videoHash, videoSize: file?.videoSize }
  const extra = subtitleExtra(f)
  await Promise.all(active().map(async (a) => {
    const chosen = pick(a, 'subtitles', types, ids)
    if (!chosen) return
    try {
      const d = await getJson<{ subtitles?: { url?: string; lang?: string; SubFileName?: string; release?: string; id?: string }[] }>(
        resourceUrl(a, 'subtitles', chosen.type, chosen.id, extra), { ttl: 30 * 60_000, timeout: 12000 })
      for (const s of d.subtitles ?? []) if (s.url) found.push({ url: s.url, lang: s.lang ?? '', from: a.manifest.name, release: s.release ?? s.SubFileName, order: order++ })
    } catch { /* addon de legenda fora do ar: segue com os outros */ }
  }))
  return rankSubtitles(found, f.filename)
}
