import { isTV } from './lib/tv'

export type CatalogItem = {
  ref: string; source: string; type: string; id: string; kind: 'MOVIE' | 'SERIES' | 'ANIME'
  title: string; originalTitle?: string; overview?: string; posterUrl?: string; backdropUrl?: string
  year?: number; rating?: number; genres: string[]; episodes?: number; seasons?: number; status?: string; runtime?: number
  format?: string; studio?: string
}
export type Genre = { id: string; name: string }
export type Section = { key: string; title: string; items: CatalogItem[]; error?: string }
export type Season = { number: number; name: string; episodeCount: number; airDate?: string }
export type Episode = { number: number; name: string; overview?: string; airDate?: string; stillUrl?: string; runtime?: number }
export type GuideEpisode = { season: number; number: number; absolute: number; name: string; overview?: string; stillUrl?: string; runtime?: number }
export type Release = {
  fileIdx?: number; guid: string; title: string; resolution: string; source?: string; codec?: string; sizeBytes: number
  seeders?: number; leechers?: number; indexer: string; indexerId: number; publishDate?: string
  magnetUrl?: string; downloadUrl?: string; infoUrl?: string; audioHints: string[]; subtitleHints: string[]
  season?: number; seasonEnd?: number; episode?: number
}
export type Usage = { total: number; free: number; used: number }
export type Location = {
  id: number; name: string; path: string; kind: string; isDefault: boolean; exists: boolean; writable: boolean
  usage: Usage; percentUsed: number; lowSpace: boolean; offline: boolean
}
export type Disk = { name: string; fsType: string; rootIndex: number; relativePath: string; usage: Usage; writable: boolean }
export type Root = { index: number; path: string; exists: boolean; usage: Usage }
export type MediaFolder = { name: string; path: string; rootIndex: number; relativePath: string; kind: string; locationId?: number; ignored: boolean }
export type DiskSource = { name: string; path: string; fsType: string; disk: boolean; usage: Usage; writable: boolean; folders: MediaFolder[] }
export type Discovery = { autoRegister: boolean; sources: DiskSource[]; warnings: { code: string; message: string }[] }
export type Download = {
  id: number; title: string; kind: string; indexer?: string; status: string; progress: number; sizeBytes: number
  downloadedBytes: number; dlSpeed: number; upSpeed: number; etaSeconds?: number; destination: string
  errorMessage?: string; createdAt: string
}
export type LibraryFile = {
  id: string; name: string; group: string; kind: string; sizeBytes: number; season?: number; episode?: number
  location: string; relativePath: string; modified: string
  /** Resolução do vídeo ("1080p", "4K"…), quando conhecida. */
  quality?: string | null
}
export type Indexer = { id: number; name: string; enabled: boolean; protocol: string; privacy: string; implementation: string; failing: boolean; flareSolverr?: boolean }
export type IndexerSuggestion = { definitionName: string; name: string; description: string; cloudflare: boolean; added: boolean }
export type Integration = {
  service: string; label: string; baseUrl?: string; username?: string; hasSecret: boolean; enabled: boolean; configured: boolean; source: string
}

const KEY = 'streamhub.auth'
// na TV o login fica salvo (ninguém quer digitar a senha no controle remoto toda vez que abre o app)
const store = () => (isTV ? localStorage : sessionStorage)
export const auth = {
  get: () => store().getItem(KEY),
  set: (user: string, pass: string) => store().setItem(KEY, 'Basic ' + btoa(`${user}:${pass}`)),
  clear: () => store().removeItem(KEY),
}

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message) }
}

export function authHeaders(): Record<string, string> {
  const a = auth.get()
  return a ? { Authorization: a } : {}
}

export async function api<T = unknown>(path: string, init: RequestInit & { json?: unknown } = {}): Promise<T> {
  const headers: Record<string, string> = { ...authHeaders() }
  if (init.json !== undefined) headers['Content-Type'] = 'application/json'
  const res = await fetch('/api' + path, {
    ...init, headers: { ...headers, ...(init.headers as Record<string, string>) },
    body: init.json !== undefined ? JSON.stringify(init.json) : init.body,
  })
  if (res.status === 401) {
    auth.clear()
    window.dispatchEvent(new Event('streamhub:logout'))
  }
  if (!res.ok) {
    let body: { code?: string; message?: string } = {}
    try { body = await res.json() } catch { /* sem corpo */ }
    throw new ApiError(res.status, body.code ?? 'ERROR', body.message ?? `Erro ${res.status}`)
  }
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const fmtBytes = (n: number) => {
  if (!n) return '0 B'
  const u = ['B', 'KB', 'MB', 'GB', 'TB']
  const i = Math.min(Math.floor(Math.log(n) / Math.log(1024)), u.length - 1)
  return `${(n / 1024 ** i).toFixed(i > 1 ? 1 : 0)} ${u[i]}`
}
export const fmtEta = (s?: number) => {
  if (s == null) return '—'
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60)
  return h ? `${h}h ${m}m` : m ? `${m}m ${s % 60}s` : `${s}s`
}
export const kindLabel: Record<string, string> = { MOVIE: 'Filme', SERIES: 'Série', ANIME: 'Anime', GENERAL: 'Geral' }
export type Person = { name: string; role?: string; photoUrl?: string }
/** tvId: série do TMDB de onde vêm as temporadas (num anime, a correspondente encontrada pelo título). */
/** searchTitles: nomes para buscar downloads, começando pelo inglês (como os releases costumam ser nomeados). */
export type TitleDetailsT = { item: CatalogItem; seasons: Season[]; directors: Person[]; cast: Person[]; tvId?: string | null; searchTitles?: string[] }
export type AudioTrack = { index: number; codec?: string; language?: string; title?: string; channels: number }
export type SubTrack = { index: number; codec?: string; language?: string; title?: string; textBased: boolean }
/** Trecho que o player oferece pular: dos capítulos do arquivo ou, em animes sem capítulos, do AniSkip. */
/** mixed: a abertura/encerramento passa junto com cenas novas do episódio (marcado no AniSkip como "mixed-op"). */
export type SkipSegment = { kind: 'intro' | 'recap' | 'credits' | 'preview'; start: number; end: number; mixed?: boolean }
export type MediaInfo = { duration: number; videoCodec?: string; directPlay: boolean; audio: AudioTrack[]; subtitles: SubTrack[]; skips?: SkipSegment[]; fonts?: number; quality?: string | null
  /** só nas fontes dos addons: o que mostrar no player e para onde voltar */
  title?: string; subtitle?: string; poster?: string; back?: string; check?: StreamCheck | null
  /** fonte de addon: os addons de legenda ainda não responderam (o player pede a lista de novo) */
  subsPending?: boolean
  /** fonte de addon com "Dublado sincronizado": o áudio em português vem de outra fonte (pronto, a faixa {@code index}) */
  dub?: DubStatus | null
  /** fonte de addon: a conferência de que o vídeo é mesmo o título (duração e áudio contra uma fonte de nome conferido) */
  verify?: VerifyStatus | null }

export type VerifyStatus = { state: 'CHECKING' | 'SAME' | 'DIFFERENT' | 'UNSURE'; message?: string | null; reference?: string | null }

export type DubStatus = { state: 'SYNCING' | 'READY' | 'FAILED'; message: string; source?: string | null; index?: number | null
  offset?: number | null; speed?: number | null; done: number; total: number }

/** Legendas em português achadas pelos addons de legenda para um vídeo da biblioteca. */
export type SubtitleCandidate = { key: string; lang: 'pt-BR' | 'pt-PT'; language: string; source: string; release?: string | null; sameRelease: boolean }
export type SubtitleSearch = { title: string; episode?: string | null; candidates: SubtitleCandidate[]; addons: string[]; failed: string[]; note?: string | null }
export type SubtitleApplied = { index: number; label: string; synced: boolean; shiftMs: number; message: string }
/** O vídeo já tem legenda de texto em português (embutida ou baixada)? */
export const hasPortugueseSub = (i: MediaInfo) => i.subtitles.some((s) => s.language === 'por' && s.textBased)

const STATUS: Record<string, string> = {
  FINISHED: 'Finalizado', RELEASING: 'Em exibição', NOT_YET_RELEASED: 'Em breve', CANCELLED: 'Cancelado', HIATUS: 'Em hiato',
  'Returning Series': 'Em exibição', Ended: 'Finalizada', Released: 'Lançado', Canceled: 'Cancelada', 'In Production': 'Em produção',
}
export const statusPt = (s?: string) => (s ? STATUS[s] ?? s : undefined)

const FORMAT: Record<string, string> = { TV: 'Série de TV', TV_SHORT: 'Curta', MOVIE: 'Filme', SPECIAL: 'Especial', OVA: 'OVA', ONA: 'ONA', MUSIC: 'Música' }
export const formatPt = (f?: string) => (f ? FORMAT[f] ?? f : undefined)

const GENRES: Record<string, string> = {
  Action: 'Ação', Adventure: 'Aventura', Comedy: 'Comédia', Drama: 'Drama', Fantasy: 'Fantasia', Horror: 'Terror',
  'Mahou Shoujo': 'Garota Mágica', Mecha: 'Mecha', Music: 'Música', Mystery: 'Mistério', Psychological: 'Psicológico',
  Romance: 'Romance', 'Sci-Fi': 'Ficção Científica', 'Slice of Life': 'Cotidiano', Sports: 'Esportes',
  Supernatural: 'Sobrenatural', Thriller: 'Suspense', Ecchi: 'Ecchi',
}
export const genrePt = (g: string) => GENRES[g] ?? g

/** Progresso de reprodução na cópia deste navegador; quem grava e sincroniza com o servidor é lib/progress. */
export const progressOf = (id: string) => {
  try {
    const pos = Number(localStorage.getItem('streamhub.pos.' + id)) || 0
    const dur = Number(localStorage.getItem('streamhub.dur.' + id)) || 0
    const last = Number(localStorage.getItem('streamhub.last.' + id)) || 0
    const done = localStorage.getItem('streamhub.done.' + id) === '1'
    return { pos, dur, last, done, ratio: dur > 0 ? Math.min(1, pos / dur) : 0 }
  } catch { return { pos: 0, dur: 0, last: 0, done: false, ratio: 0 } }
}

export type DownloadFile = { index: number; name: string; size: number; progress: number; selected: boolean }


// ---- assistir enquanto baixa (torrent) ----
/** Vídeo do player que ainda está baixando: tamanho e quanto já chegou em sequência desde o começo. */
export type DownloadState = { downloading: boolean; size: number; buffered: number; watchOnly: boolean }
export type WatchFile = { index: number; name: string; size: number; season?: number | null; episode?: number | null; progress: number }
/** METADATA: esperando o torrent; CHOOSE: escolha o episódio; BUFFERING: baixando o começo; READY: fileId abre o player. */
export type WatchStatus = {
  phase: 'METADATA' | 'CHOOSE' | 'BUFFERING' | 'READY' | 'ERROR'; message?: string; files: WatchFile[]
  fileIndex?: number | null; fileId?: string | null; fileName?: string | null; fileSize: number; buffered: number; needed: number
  fileProgress: number; dlSpeed: number; seeds?: number | null; peers?: number | null
}

// ---- addons (protocolo do Stremio/Nuvio) ----
export type AddonInfo = {
  id: number; manifestId: string; name: string; version?: string; description?: string; logo?: string; types: string[]
  resources: string[]; catalogs: number; enabled: boolean; position: number; host?: string; configurable: boolean
}
export type StoreAddon = { transportUrl: string; name: string; description?: string; logo?: string; types: string[]; resources: string[]; configurationRequired: boolean; installed: boolean }
export type StoreSection = { id: string; name: string; addons: StoreAddon[] }
export type AddonCatalog = { addonId: number; addonName: string; type: string; id: string; name: string; searchable: boolean; browsable: boolean; genres: string[] }
export type MetaPreview = {
  id: string; type: string; name: string; poster?: string; posterShape?: string; background?: string; description?: string
  releaseInfo?: string; rating?: number; genres: string[]
}
export type AddonVideo = { id: string; title?: string; season?: number; episode?: number; released?: string; thumbnail?: string; overview?: string }
export type AddonMeta = MetaPreview & { logo?: string; cast: string[]; director: string[]; runtime?: string; videos: AddonVideo[]; addonName: string }
/** Fonte de um addon. HTTP toca pelo servidor; TORRENT vai para o qBittorrent (assistir enquanto baixa); EXTERNAL abre fora. */
export type AddonStream = {
  key: string; addonId: number; addonName: string; name?: string; description?: string; kind: 'HTTP' | 'TORRENT' | 'EXTERNAL'
  infoHash?: string; fileIdx?: number; magnet?: string; filename?: string; resolution: string; source?: string; codec?: string; hdr?: string
  sizeBytes?: number; seeders?: number; audioHints: string[]; subtitleHints: string[]; notWebReady: boolean; bingeGroup?: string; externalUrl?: string
}
export type StreamsResult = { type: string; ids: string[]; streams: AddonStream[]; errors: { addon: string; message: string }[]; addons: number }
/** Verificação antes de tocar: estabilidade da conexão e qualidade real do vídeo. */
export type StreamCheck = {
  kind: 'HTTP' | 'TORRENT'; verdict: 'ESTAVEL' | 'ATENCAO' | 'INSTAVEL' | 'OFFLINE'; headline: string; issues: string[]; notes: string[]
  ttfbMs?: number; mbps?: number; requiredMbps?: number; seekable?: boolean; sizeBytes?: number; stalls?: number
  resolution?: string; claimedResolution?: string; width?: number; height?: number; videoCodec?: string; hdr?: string; fps?: number
  bitrateMbps?: number; duration?: number; tier?: 'ALTA' | 'BOA' | 'MEDIA' | 'BAIXA'; tierNote?: string; audio: string[]; subtitles: string[]
  browserPlayable?: boolean; seeders?: number
}

/** Item de catálogo de addon no formato dos cartões do StreamHub (abre a página do título pelo addon). */
export const metaToItem = (m: MetaPreview): CatalogItem => {
  const year = parseInt(m.releaseInfo ?? '', 10)
  return {
    ref: `addon:${m.type}:${m.id}`, source: 'addon', type: m.type, id: encodeURIComponent(m.id),
    kind: m.type === 'movie' ? 'MOVIE' : m.type === 'anime' ? 'ANIME' : 'SERIES',
    title: m.name, overview: m.description, posterUrl: m.poster, backdropUrl: m.background,
    year: Number.isFinite(year) ? year : undefined, rating: m.rating, genres: m.genres ?? [],
  }
}
