import type { Skip } from './anilist'
import type { Source, Subtitle } from './addons'
import { getSettings, load, POS_KEY, save, saveProgress, type Progress } from './store'

/** Abre o player nativo (ExoPlayer) e acompanha o que acontece nele (posição, fim do episódio). */

export type PlayRequest = {
  ref: string; title: string; cover?: string; banner?: string
  episode?: number; episodeTitle?: string; label: string
  source: Source; subtitles: Subtitle[]; skips: Skip[]; hasNext: boolean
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

export function play(r: PlayRequest) {
  current = r
  const s = getSettings()
  const start = load<number>(POS_KEY(r.ref, r.episode), 0)
  const payload = {
    url: r.source.url, headers: r.source.headers, title: r.title, subtitle: r.label,
    advertised: r.source.resolution || 0, ptbr: r.source.ptbr, hls: /\.m3u8($|[?&#])|[?&][^=]*=\.m3u8/i.test(r.source.url ?? ''), subtitles: r.subtitles, skips: r.skips, startMs: Math.max(0, Math.round(start * 1000)),
    hasNext: r.hasNext, autoSkip: s.autoSkip, subtitleSize: s.subtitleSize, addon: r.source.addon,
  }
  if (window.Native) { window.Native.play(JSON.stringify(payload)); return }
  // navegador (desenvolvimento): abre o vídeo numa aba
  window.open(r.source.url, '_blank', 'noopener')
}
