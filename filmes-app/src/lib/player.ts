import type { Source, Subtitle } from './addons'

/** Trecho para pular (abertura, recapitulação): os filmes e séries ainda não têm de onde tirar. */
export type Skip = { kind: 'op' | 'ed' | 'recap'; start: number; end: number }
import { isDesktop } from './native'
import { getSettings, load, POS_KEY, save, saveProgress, type Progress } from './store'

export type DesktopPayload = {
  ref: string; episode?: number
  url: string; headers: Record<string, string>; torrent: boolean; torrentHash?: string; title: string; subtitle: string; ptbr: boolean
  subtitles: Subtitle[]; startMs: number; hasNext: boolean; dubFirst: boolean; subtitleSize: 'p' | 'm' | 'g'
}
let openDesktop: ((p: DesktopPayload) => void) | null = null
export function setDesktopPlayer(fn: typeof openDesktop) { openDesktop = fn }

/** Abre o player nativo (ExoPlayer) e acompanha o que acontece nele (posição, fim do episódio). */

export type PlayRequest = {
  ref: string; title: string; cover?: string; banner?: string
  episode?: number; episodeTitle?: string; label: string
  source: Source; subtitles: Subtitle[]; skips: Skip[]; hasNext: boolean
  /** fonte de torrent já iniciada no aparelho: o player lê pelo endereço local */
  torrent?: { hash: string; url: string }
}
export type Closed = { position: number; duration: number; ended: boolean; next: boolean; width?: number; height?: number }

let onClosed: ((c: Closed, r: PlayRequest) => void) | null = null
let current: PlayRequest | null = null

/** Quem abriu o player decide o que fazer ao voltar (ex.: abrir o próximo episódio). */
export function setPlayerListener(fn: typeof onClosed) { onClosed = fn }

window.__playerClosed = (json: string) => {
  const r = current
  if (!r) return
  let c: Closed
  try { c = JSON.parse(json) as Closed } catch { return }
  const finished = c.ended || (c.duration > 0 && c.position / c.duration > 0.9)
  const pos = finished ? 0 : c.position
  save(POS_KEY(r.ref, r.episode), pos)
  const p: Progress = {
    ref: r.ref, title: r.title, cover: r.cover, banner: r.banner, episode: r.episode, episodeTitle: r.episodeTitle,
    position: pos, duration: c.duration, updated: Date.now(), finished,
  }
  if (c.duration > 0 || finished) saveProgress(p)
  onClosed?.(c, r)
}

/**
 * Legenda PT-BR já na imagem: só as fontes de link dos addons brasileiros ("Legendado"). Em torrent (e pelo TorBox,
 * que guarda o infoHash) o PT-BR é uma faixa de legenda dentro do arquivo, que o player precisa ligar.
 */
export const hardsub = (s: PlayRequest['source']) => s.ptbr && s.kind === 'HTTP' && !s.infoHash

export function play(r: PlayRequest) {
  current = r
  const s = getSettings()
  const start = load<number>(POS_KEY(r.ref, r.episode), 0)
  const url = r.torrent?.url ?? r.source.url
  const payload = {
    url, headers: r.torrent ? {} : r.source.headers, torrent: !!r.torrent, torrentHash: r.torrent?.hash, title: r.title, subtitle: r.label,
    advertised: r.source.resolution || 0, ptbr: hardsub(r.source), hls: !r.torrent && /\.m3u8($|[?&#])|[?&][^=]*=\.m3u8/i.test(url ?? ''), subtitles: r.subtitles, skips: r.skips, startMs: Math.max(0, Math.round(start * 1000)),
    hasNext: r.hasNext, autoSkip: false,
    // dublado: áudio em português primeiro e, tocando dublado, sem legenda automática; legendado: áudio original
    audioLangs: s.audio === 'dub' ? ['pt-BR', 'pt'] : [], dubFirst: s.audio === 'dub', subtitleSize: s.subtitleSize, addon: r.source.addon,
  }
  // no computador o player é uma tela do próprio app
  if (isDesktop) { openDesktop?.({ ...payload, ref: r.ref, episode: r.episode, url: url ?? '', headers: payload.headers ?? {} }); return }
  if (window.Native) { window.Native.play(JSON.stringify(payload)); return }
  // navegador (desenvolvimento): abre o vídeo numa aba
  window.open(url, '_blank', 'noopener')
}
