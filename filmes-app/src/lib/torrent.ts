import { isNative, nativeCall } from './native'
import type { Source } from './addons'

/**
 * Torrent no próprio celular: o Android baixa só o arquivo do filme ou episódio, na ordem do vídeo, e o player assiste
 * enquanto baixa (por um endereço local). Ao fechar o player, o torrent sai e o arquivo é apagado.
 */

export type TorrentStarted = { hash: string; name: string; size: number; url: string; files: number }
export type TorrentStatus = {
  state: 'idle' | 'metadata' | 'buffering' | 'ready'; error?: string
  peers?: number; seeds?: number; rate?: number; buffer?: number; done?: number; size?: number; name?: string; url?: string
  videoHash?: string; videoSize?: number
}

export const torrentSupported = () => isNative

/** {@code episodes} e {@code season}: o episódio, para achar o arquivo certo nos pacotes de temporada. */
export function startTorrent(s: Source, episodes: (number | undefined)[] = [], season?: number): Promise<TorrentStarted> {
  return nativeCall<TorrentStarted>('torrent.start', {
    infoHash: s.infoHash ?? null, magnet: s.magnet ?? null, fileIdx: s.fileIdx ?? -1, filename: s.filename ?? '',
    episodes: [...new Set(episodes.filter((n): n is number => !!n && n > 0))], season: season ?? 0,
    trackers: s.trackers ?? [], name: s.filename ?? s.description.split('\n')[0] ?? '', timeoutMs: 90_000,
  })
}

export const torrentStatus = () => nativeCall<TorrentStatus>('torrent.status', {})
/** Hash da fonte (do campo infoHash ou do magnet). */
export const torrentHash = (s: Source) => (s.infoHash ?? /btih:([0-9a-f]{40})/i.exec(s.magnet ?? '')?.[1])?.toLowerCase()

/** Para o torrent desta fonte (sem hash, o que estiver ativo) e apaga o arquivo. */
export const stopTorrent = (hash?: string) => nativeCall<unknown>('torrent.stop', { hash: hash ?? null }).catch(() => undefined)

export const fmtRate = (bytesPerSec?: number) => ((bytesPerSec ?? 0) / 1024 / 1024).toFixed(1).replace('.', ',') + ' MB/s'
