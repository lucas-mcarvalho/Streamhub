import type { Release } from '../api'

type Rule = { types: string[], prefixes: string[] }
export type Addon = { url: string, name: string, enabled: boolean, rules: Rule[] }
export type Source = { label: string, quality: number, url?: string, release?: Release }
export const animePreset: Addon = {
  name: 'Nyaa.si · AnimeTosho · TokyoTosho · AniDex',
  url: 'https://torrentio.strem.fun/providers=nyaasi,animetosho,tokyotosho,anidex/manifest.json',
  enabled: true,
  rules: [{ types: ['movie', 'series', 'anime'], prefixes: ['tt', 'kitsu'] }],
}

// Dados das fichas do Nyaa (faixa ASS CR_Portuguese(Brazil), vídeo 1920 × 1080).
// A bandeira de Portugal no Torrentio, isoladamente, não identifica a variante.
const brazilianSubs = new Set([
  'dc185def0e2d5f3d23c22b555413bce137bca5de', // Nyaa 2191403
  '0550eba1217cf385d3ca30ef8fb2efb0d839061a', // Nyaa 2194042
])
export function preference(s: Source) {
  const br = /pt[-_ ]?br|portuguese.{0,3}brazil|🇧🇷/i.test(s.label)
  const possible = /🇵🇹|multi[- ]?sub/i.test(s.label)
  return (s.quality === 1080 ? 4 : 0) + (br ? 2 : possible ? 1 : 0)
}

const key = 'streamhub.addons.v1'
const presetKey = key + '.nyaa'
export function installed(): Addon[] {
  try {
    const list: Addon[] = JSON.parse(localStorage.getItem(key) || '[]')
    if (!localStorage.getItem(presetKey) && !list.some(a => a.url === animePreset.url)) return [animePreset, ...list]
    return list
  } catch { return [] }
}
export function save(list: Addon[]) {
  localStorage.setItem(key, JSON.stringify(list))
  localStorage.setItem(presetKey, '1')
  cache.clear()
}

const cache = new Map<string, { until: number, data: Promise<any> }>()
async function read(url: string, ttl = 0): Promise<any> {
  const hit = cache.get(url)
  if (hit && hit.until > Date.now()) return hit.data
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 6500)
  const data = (async () => {
    try {
      const r = await fetch(url, { signal: controller.signal, credentials: 'omit', referrerPolicy: 'no-referrer', cache: 'no-store' })
      if (!r.ok) throw new Error('HTTP ' + r.status)
      if (Number(r.headers.get('content-length')) > 12000000) throw new Error('Resposta grande demais')
      return await r.json()
    } catch (e) {
      cache.delete(url)
      if (controller.signal.aborted) throw new Error('Tempo esgotado')
      if (e instanceof TypeError) throw new Error('Sem conexão ou bloqueio de acesso (CORS)')
      if (e instanceof SyntaxError) throw new Error('O link não retornou JSON válido')
      throw e
    } finally { clearTimeout(timer) }
  })()
  if (ttl) {
    if (cache.size >= 60) cache.delete(cache.keys().next().value!)
    cache.set(url, { until: Date.now() + ttl, data })
  }
  return data
}

function https(raw: string) {
  try {
    const u = new URL(raw)
    if (u.protocol === 'https:' && !u.username && !u.password && !u.hash) return u
  } catch { /* inválida */ }
}
export async function verify(raw: string): Promise<Addon> {
  const u = https(raw.trim().replace(/^stremio:\/\//i, 'https://'))
  if (!u || !u.pathname.endsWith('/manifest.json')) throw new Error('Use o link HTTPS ou stremio:// do manifest.json')
  const m = await read(u.href)
  if (!m || !['name','id','version'].every(k => typeof m[k] === 'string' && m[k].trim()) ||
      !Array.isArray(m.resources) || !Array.isArray(m.types)) throw new Error('Manifesto incompleto')
  if (m.behaviorHints?.configurationRequired) throw new Error('Configure o addon no site dele e copie o link configurado')
  const rules: Rule[] = []
  for (const r of m.resources) {
    if (r !== 'stream' && r?.name !== 'stream') continue
    const types = r.types ?? m.types
    const prefixes = r.idPrefixes ?? m.idPrefixes ?? []
    if (Array.isArray(types) && types.some(t => ['anime','series','movie'].includes(t)) &&
        Array.isArray(prefixes) && (!prefixes.length || prefixes.some(p => typeof p === 'string' && /^(tt|kitsu|anilist)/.test(p)))) {
      rules.push({ types, prefixes })
    }
  }
  if (!rules.length) throw new Error('Sem recurso stream compatível com AniList, Kitsu ou IMDb')
  return { url: u.href, name: u.href === animePreset.url ? animePreset.name : m.name.slice(0, 80), enabled: true, rules }
}

export function quality(label: string) {
  const match = label.match(/\b(2160|1440|1080|720|576|480|360)(?:p|i)?\b/i)
  return match ? Number(match[1]) : /\b4k\b/i.test(label) ? 2160 : 0
}
export function dimensions(width: number, height: number, expected: number) {
  if (!width || !height) return 'Verificando resolução…'
  return `${width} × ${height}${expected ? expected === height ? ' · confere com o anúncio' : ` · anunciado ${expected}p` : ''}`
}
export function parseSource(s: any, name: string, episode?: number): Source | undefined {
  if (!s || s.behaviorHints?.proxyHeaders) return
  const label = [s.name, s.title || s.description || s.behaviorHints?.filename].filter(x => typeof x === 'string').join(' · ').slice(0, 350) || name
  const q = quality(label)
  if (typeof s.url === 'string' && https(s.url)) return { label, quality: q, url: s.url }
  if (typeof s.infoHash !== 'string' || !/^[0-9a-f]{40}$/i.test(s.infoHash)) return
  const hash = s.infoHash.toLowerCase()
  if (s.fileIdx != null && (!Number.isSafeInteger(s.fileIdx) || s.fileIdx < 0)) return
  const tagged = brazilianSubs.has(hash) && (s.fileIdx ?? 0) === 0
  const trackers = ['udp://tracker.opentrackr.org:1337/announce', 'udp://open.stealth.si:80/announce',
    'udp://open.demonii.com:1337/announce', 'udp://exodus.desync.com:6969/announce']
    .filter(t => Array.isArray(s.sources) && s.sources.includes('tracker:' + t))
    .map(t => '&tr=' + encodeURIComponent(t)).join('')
  const display = tagged ? 'Legenda PT-BR · 1920 × 1080 conforme ficha do Nyaa · ' + label : label
  return { label: display, quality: q, release: {
    title: label.slice(0, 190), guid: hash, indexer: name, indexerId: 0, sizeBytes: 0,
    resolution: q ? q + 'p' : '', audioHints: [], subtitleHints: tagged ? ['PT-BR'] : [], episode,
    fileIdx: s.fileIdx, magnetUrl: 'magnet:?xt=urn:btih:' + hash + trackers,
  } }
}

export async function searchAddon(a: Addon, anime: string, ep: number, movie: boolean) {
  const accepts = (type: string, id: string) => a.rules.some(r => r.types.includes(type) &&
    (!r.prefixes.length || r.prefixes.some(p => id.startsWith(p))))
  const kind = movie ? 'movie' : 'series'
  const query = async (id: string) => {
    const type = accepts(kind, id) ? kind : accepts('anime', id) ? 'anime' : ''
    if (!type) return null
    const u = new URL(a.url)
    u.pathname = u.pathname.replace(/manifest\.json$/, `stream/${type}/${id}.json`)
    const result = await read(u.href, 90000)
    if (!Array.isArray(result?.streams)) throw new Error('Resposta sem lista de fontes')
    return result.streams.slice(0, 100).map((s: unknown) => parseSource(s, a.name, movie ? undefined : ep))
      .filter((s: Source | undefined): s is Source => !!s) as Source[]
  }
  const suffix = movie ? '' : ':' + ep
  if (a.rules.some(r => r.prefixes.some(p => p.startsWith('anilist')))) {
    const direct = await query('anilist:' + anime + suffix)
    if (direct) return direct
  }
  const d = await read('https://api.ani.zip/mappings?anilist_id=' + encodeURIComponent(anime), 3600000)
  const m = d?.mappings
  const e = d?.episodes?.[ep]
  const kitsu = /^\d+$/.test(m?.kitsu_id) && 'kitsu:' + m.kitsu_id + suffix
  const imdb = /^tt\d+$/.test(m?.imdb_id) && (movie ? m.imdb_id :
    e?.seasonNumber > 0 && e?.episodeNumber > 0 && `${m.imdb_id}:${Number(e.seasonNumber)}:${Number(e.episodeNumber)}`)
  let empty = false
  for (const id of [kitsu, imdb]) {
    if (!id) continue
    const sources = await query(id)
    if (sources?.length) return sources
    if (sources) empty = true
  }
  if (!empty) throw new Error('Sem ID compatível para este episódio')
  return []
}


export type EpisodeKey = { anime: string, ep: number, movie: boolean }
export type Caption = { url: string, name: string, br: boolean }

export async function externalList({anime, ep, movie}: EpisodeKey): Promise<Caption[]> {
  const d = await read('https://api.ani.zip/mappings?anilist_id=' + encodeURIComponent(anime), 3600000)
  const imdb = d?.mappings?.imdb_id
  const e = d?.episodes?.[ep]
  if (!/^tt[0-9]+$/.test(imdb) || (!movie && !(e?.seasonNumber > 0 && e?.episodeNumber > 0))) {
    throw new Error('Episódio sem correspondência no IMDb')
  }
  const path = movie ? 'movie/' + imdb : 'series/' + imdb + ':' + Number(e.seasonNumber) + ':' + Number(e.episodeNumber)
  const data = await read('https://opensubtitles-v3.strem.io/subtitles/' + path + '.json', 300000)
  if (!Array.isArray(data?.subtitles)) throw new Error('Resposta inválida do OpenSubtitles')
  const results: Caption[] = []
  for (const x of data.subtitles) {
    if (!x || !/^(por|pob|pbr|pt|pt[-_]br|pb)$/i.test(x.lang)) continue
    if (!movie && ((x.season != null && Number(x.season) !== Number(e.seasonNumber)) ||
        (x.episode != null && Number(x.episode) !== Number(e.episodeNumber)))) continue
    const u = https(x.url)
    if (!u || !/^subs[0-9]*[.]strem[.]io$/.test(u.hostname)) continue
    const name = String(x.subtitleFileName || x.movieReleaseName || 'OpenSubtitles')
    const br = /^(pob|pbr|pb|pt[-_]br)$/i.test(x.lang) || /pt[-_. ]?br|brazil|brasil/i.test(name)
    results.push({url:u.href, name, br})
  }
  return results.sort((a,b) => Number(b.br) - Number(a.br))
}
