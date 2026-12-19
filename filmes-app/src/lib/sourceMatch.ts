/**
 * A fonte é mesmo do título escolhido? Os addons às vezes devolvem outro filme (o "Corra!" de 2017 que vinha como
 * "Corra, Querida, Corra", de 2022) ou outro episódio. Pelo nome do arquivo dá para conferir o ano e o SxxEyy; fontes
 * sem nome de arquivo (só "Corra! · Dublado") ficam sem veredito aqui e são conferidas pelo áudio ao tocar.
 *
 * O mesmo arquivo existe em frontend/src/lib e em filmes-app/src/lib (e as mesmas regras em Kotlin no app de TV).
 */

export type Expect = { titles: string[]; year?: number; season?: number; episode?: number; movie: boolean }
export type SourceText = { filename?: string; description?: string; name?: string; torrent: boolean }
export type NameCheck = { verdict: 'ok' | 'bad' | 'unknown'; reason?: string; release?: string }

const fold = (t: string) => t.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase()
/** Só letras e números, separados por um espaço. */
export const words = (t: string) => fold(t).replace(/&/g, ' and ').replace(/[^\p{L}\p{N}]+/gu, ' ').trim()

const TAGS = /\b(2160p|1440p|1080[pi]|720p|576p|540p|480p|360p|4k|uhd|fhd|hdr10|hdr|dv|web.?dl|webrip|web|bluray|blu.?ray|bdrip|brrip|remux|hdtv|x26[45]|h.?26[45]|hevc|avc|aac|ac3|dts|dual|dublado|legendado|nacional|multi|mkv|mp4|avi|m2ts)\b/gi

/** Sobra um nome depois de tirar qualidade e extensão? ("2160p" sozinho não é nome de arquivo; "1917 2019" é.) */
function named(t: string) {
  const w = words(t.replace(TAGS, ' '))
  return w.replace(/\b\d+\b/g, ' ').replace(/\s+/g, '').length >= 2 || (w.match(/\b\d+\b/g) ?? []).length >= 2
}

/** O nome do lançamento que dá para conferir: o do arquivo ou, nos torrents, a primeira linha da descrição. */
export function releaseName(s: SourceText): string | undefined {
  const file = s.filename?.split(/[\\/]/).pop()?.trim()
  if (file && named(file)) return file
  if (s.torrent) {
    const line = (s.description ?? '').split('\n')[0].replace(/^[^\p{L}\p{N}[(]+/u, '').trim()
    if (line && named(line)) return line
  }
}

/** Variações do título que contam como o mesmo nome ("The Office" → "office"; "&" → "and"). */
function variants(titles: string[]) {
  const out = new Set<string>()
  for (const t of titles) {
    const w = words(t)
    if (w.length < 2) continue
    out.add(w)
    out.add(w.replace(/^(the|a|an|o|a|os|as) /, ''))
    out.add(w.replace(/\band\b/g, 'e'))
  }
  return [...out].filter((w) => w.length >= 2)
}

const YEAR = /^(19[2-9]\d|20[0-4]\d)$/
const SXE = /\bs(\d{1,2})[ ._-]?e(\d{1,3})(?:[ ._-]?-?[ ._-]?e?(\d{1,3}))?\b|\b(\d{1,2})x(\d{2,3})\b/i

/** Temporada e episódios (S01E05, S01E05-E06, 1x05) no nome; nulo se não houver. */
export function episodeOf(name: string): { season: number; from: number; to: number } | undefined {
  const m = fold(name).replace(/[._]/g, ' ').match(SXE)
  if (!m) return
  if (m[4]) return { season: Number(m[4]), from: Number(m[5]), to: Number(m[5]) }
  const from = Number(m[2])
  const to = m[3] && Number(m[3]) > from ? Number(m[3]) : from
  return { season: Number(m[1]), from, to }
}

/** Confere o nome da fonte com o título, o ano (filme) e o episódio (série). */
export function checkName(s: SourceText, e: Expect): NameCheck {
  const release = releaseName(s)
  if (!release) return { verdict: 'unknown' }
  const titles = variants(e.titles)
  const w = ' ' + words(release) + ' '
  const titled = titles.some((t) => w.includes(' ' + t + ' '))

  if (!e.movie && e.season != null && e.episode != null) {
    const ep = episodeOf(release)
    if (ep && (ep.season !== e.season || e.episode < ep.from || e.episode > ep.to)) {
      const n = ep.from === ep.to ? `E${ep.from}` : `E${ep.from}–E${ep.to}`
      return { verdict: 'bad', reason: `É o episódio T${ep.season} ${n}`, release }
    }
    // pacote com vários episódios (S01E01-E12): o arquivo que toca é escolhido dentro dele, então fica sem veredito
    return { verdict: titled && ep && ep.to - ep.from <= 3 ? 'ok' : 'unknown', release }
  }

  if (e.movie && e.year) {
    // anos no nome, fora os que fazem parte do título ("Blade Runner 2049", "1917")
    let rest = w
    for (const t of titles) rest = rest.split(' ' + t + ' ').join(' ')
    const years = rest.trim().split(' ').filter((x) => YEAR.test(x)).map(Number)
    if (years.length && !years.some((y) => Math.abs(y - e.year!) <= 1)) {
      return { verdict: 'bad', reason: `É de ${years[0]}; o filme é de ${e.year}`, release }
    }
  }
  return { verdict: titled ? 'ok' : 'unknown', release }
}

// ------------------------------------------------------------------ fontes marcadas (erradas ou conferidas)

export type Mark = 'bad' | 'ok'
type SourceId = { addon: string; name?: string; description?: string; filename?: string; infoHash?: string; fileIdx?: number }
type AnySource = {
  addon?: string; addonName?: string; name?: string | null; description?: string | null; filename?: string | null
  infoHash?: string | null; fileIdx?: number | null
}

/** Os campos que identificam a fonte, do formato de qualquer um dos apps. */
export const sourceId = (s: AnySource): SourceId => ({
  addon: s.addon ?? s.addonName ?? '', name: s.name ?? undefined, description: s.description ?? undefined,
  filename: s.filename ?? undefined, infoHash: s.infoHash ?? undefined, fileIdx: s.fileIdx ?? undefined,
})

/**
 * Identidade da fonte entre uma consulta e outra: o link muda a cada vez (tem chave e validade), então vale o torrent
 * (hash e arquivo) ou o que o addon mostra (nome, descrição e arquivo).
 */
export function ident(s: SourceId) {
  if (s.infoHash) return `${s.addon}|${s.infoHash.toLowerCase()}|${s.fileIdx ?? ''}`
  return `${s.addon}|${words([s.name, s.description, s.filename].filter(Boolean).join(' '))}`
}

const MARKS = 'sourceMarks'
type Marks = Record<string, Record<string, Mark>>

function readMarks(): Marks {
  try { return JSON.parse(localStorage.getItem(MARKS) ?? '{}') as Marks } catch { return {} }
}

/** Marcas de um vídeo (filme ou episódio: o id do Stremio, "tt5052448" ou "tt0944947:1:2"). */
export function marksFor(video?: string): Record<string, Mark> {
  return video ? readMarks()[video] ?? {} : {}
}

/** Marca (ou desmarca, com {@code null}) uma fonte de um vídeo; guarda os 400 vídeos mais recentes. */
export function setMark(video: string | undefined, id: string, mark: Mark | null) {
  if (!video) return
  const all = readMarks()
  const cur = { ...(all[video] ?? {}) }
  if (mark) cur[id] = mark
  else delete cur[id]
  delete all[video]
  if (Object.keys(cur).length) all[video] = cur
  const keys = Object.keys(all)
  for (const k of keys.slice(0, Math.max(0, keys.length - 400))) delete all[k]
  try { localStorage.setItem(MARKS, JSON.stringify(all)) } catch { /* sem espaço: segue sem guardar */ }
}

/** O que vale para a fonte: a marca (pela pessoa ou pela conferência do áudio) vem antes do nome. */
export function verdictOf(name: NameCheck, mark?: Mark): NameCheck {
  if (mark === 'bad') return { verdict: 'bad', reason: 'Marcada como fonte errada', release: name.release }
  if (mark === 'ok') return { verdict: 'ok', reason: 'Conferida pelo áudio', release: name.release }
  return name
}

/** Reprodução aberta ({@code play}: o id da sessão): de qual vídeo e fonte é, para marcar quando a conferência acabar. */
export function rememberPlay(play: string, video: string | undefined, id: string) {
  try { sessionStorage.setItem('playMark:' + play, JSON.stringify({ video, id })) } catch { /* sem armazenamento */ }
}

/** Marca a fonte de uma reprodução aberta com {@link rememberPlay}. */
export function markPlay(play: string, mark: Mark | null) {
  try {
    const r = JSON.parse(sessionStorage.getItem('playMark:' + play) ?? 'null') as { video?: string; id: string } | null
    if (r) setMark(r.video, r.id, mark)
    return !!r
  } catch { return false }
}
