/**
 * Apoio às fontes dos addons no navegador: a resolução anunciada contra a real (player) e as legendas em português do
 * OpenSubtitles (addon público do Stremio), buscadas pelo id do IMDb ou, em animes, pelo AniList via ani.zip.
 */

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
export function quality(label: string) {
  const match = label.match(/\b(2160|1440|1080|720|576|480|360)(?:p|i)?\b/i)
  return match ? Number(match[1]) : /\b4k\b/i.test(label) ? 2160 : 0
}
/** Classe da resolução pelo tamanho da imagem (1920 × 800, de filme largo, ainda é 1080p). */
export function resolutionClass(width: number, height: number) {
  if (width >= 3200 || height >= 1800) return 2160
  if (width >= 2300 || height >= 1300) return 1440
  if (width >= 1700 || height >= 900) return 1080
  if (width >= 1100 || height >= 650) return 720
  if (width >= 800 || height >= 440) return 480
  return height
}
/** O vídeo real tem resolução menor que a anunciada pela fonte. */
export function belowAdvertised(width: number, height: number, expected: number) {
  return !!(width && height && expected && resolutionClass(width, height) < expected)
}
export function dimensions(width: number, height: number, expected: number) {
  if (!width || !height) return 'Verificando resolução…'
  const real = resolutionClass(width, height)
  return `${width} × ${height}${expected ? real === expected ? ' · confere com o anúncio' : real < expected ? ` · menor que o anunciado ${expected}p` : ` · anunciado ${expected}p` : ''}`
}
/** Vídeo para buscar legendas: anime do AniList (episódio contínuo) ou id do Stremio/IMDb ("tt123", "tt123:1:2"). */
export type EpisodeKey = { anime?: string, ep?: number, movie: boolean, imdb?: string }
export type Caption = { url: string, name: string, br: boolean }

export async function externalList({anime, ep = 1, movie, imdb: stremioId}: EpisodeKey): Promise<Caption[]> {
  let imdb: string | undefined
  let e: { seasonNumber?: number, episodeNumber?: number } | undefined
  const direct = stremioId?.match(/^(tt[0-9]+)(?::([0-9]+):([0-9]+))?$/)
  if (direct) {
    imdb = direct[1]
    if (direct[2]) e = { seasonNumber: Number(direct[2]), episodeNumber: Number(direct[3]) }
  } else if (anime) {
    const d = await read('https://api.ani.zip/mappings?anilist_id=' + encodeURIComponent(anime), 3600000)
    imdb = d?.mappings?.imdb_id
    e = d?.episodes?.[ep]
  }
  if (!imdb || !/^tt[0-9]+$/.test(imdb) || (!movie && !(e && e.seasonNumber! > 0 && e.episodeNumber! > 0))) {
    throw new Error('Episódio sem correspondência no IMDb')
  }
  const path = movie || !e ? 'movie/' + imdb : 'series/' + imdb + ':' + Number(e.seasonNumber) + ':' + Number(e.episodeNumber)
  const data = await read('https://opensubtitles-v3.strem.io/subtitles/' + path + '.json', 300000)
  if (!Array.isArray(data?.subtitles)) throw new Error('Resposta inválida do OpenSubtitles')
  const results: Caption[] = []
  for (const x of data.subtitles) {
    if (!x || !/^(por|pob|pbr|pt|pt[-_]br|pb)$/i.test(x.lang)) continue
    if (!movie && e && ((x.season != null && Number(x.season) !== Number(e.seasonNumber)) ||
        (x.episode != null && Number(x.episode) !== Number(e.episodeNumber)))) continue
    const u = https(x.url)
    if (!u || !/^subs[0-9]*[.]strem[.]io$/.test(u.hostname)) continue
    const name = String(x.subtitleFileName || x.movieReleaseName || 'OpenSubtitles')
    const br = /^(pob|pbr|pb|pt[-_]br)$/i.test(x.lang) || /pt[-_. ]?br|brazil|brasil/i.test(name)
    results.push({url:u.href, name, br})
  }
  return results.sort((a,b) => Number(b.br) - Number(a.br))
}
