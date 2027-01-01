import { nativeCall } from './native'
import { cleanCue, parseSubtitles, type Cue } from './subtitles'

/**
 * Vídeo convertido pelo app do Windows. O WebView2 não toca áudio AC3/EAC3/DTS/TrueHD nem mostra as legendas de dentro
 * do arquivo: o programa copia a imagem, converte o áudio em AAC e tira a legenda, e a página toca o resultado por
 * MediaSource. Os tempos são os do arquivo original, então pular é só pedir outro ponto.
 */

export type VideoTrack = { codec: string; profile?: string; level?: number; pixFmt?: string; width?: number; height?: number }
export type Track = { codec: string; lang: string; title: string; channels?: number; main: boolean; forced: boolean }
/** {@code fonts}: as posições, no arquivo, das fontes que a legenda usa */
export type Probe = { duration: number; video: VideoTrack | null; audio: Track[]; subs: Track[]; fonts?: number[] }

/** Áudio que o próprio navegador toca. */
const PLAYABLE = /^(aac|mp3|opus|vorbis|flac|pcm_s16le|pcm_s24le)$/
/** Legendas de texto; as de imagem (PGS, VobSub) não dão para converter. */
export const isTextSub = (t: Track) => /^(ass|ssa|subrip|srt|webvtt|mov_text|text)$/.test(t.codec)

/** Legenda com estilos: vai inteira para o renderizador, sem virar texto simples. */
export const isStyled = (t?: Track) => !!t && /^(ass|ssa)$/.test(t.codec)

export const isPt = (lang: string) => /^(pt|por|pob|pb)([-_]|$)/i.test(lang) || /portug/i.test(lang)
const isBrazil = (t: Track) => /^(pob|pb|pt[-_]?br|por[-_]br)$/i.test(t.lang) || /brazil|brasil|pt[-_ ]?br/i.test(t.title)
const isPortuguese = (t: Track) => isPt(t.lang) || isBrazil(t) || /portug/i.test(t.title)

/** Legenda em português do arquivo: a do Brasil primeiro e a completa antes da que só traz letreiros. */
export function bestSub(subs: Track[]): number {
  const score = (t: Track) => !isTextSub(t) || !isPortuguese(t) ? 0
    : 1 + (isBrazil(t) ? 4 : 0) + (t.forced || /forced|signs|songs|letreiros|for[çc]ad/i.test(t.title) ? 0 : 8)
  let best = -1
  subs.forEach((t, i) => { if (score(t) > (best < 0 ? 0 : score(subs[best]))) best = i })
  return best
}

/** Áudio inicial: o português quando se quer dublado; senão, o principal do arquivo. */
export function firstAudio(audio: Track[], dub: boolean): number {
  const pt = dub ? audio.findIndex(isPortuguese) : -1
  return pt >= 0 ? pt : Math.max(0, audio.findIndex((t) => t.main))
}

/** Tipo do vídeo para o MediaSource; null: um formato que não vai em MP4. */
export function mimeOf(v: VideoTrack, audio: boolean): string | null {
  const ten = /10/.test(v.pixFmt ?? '') || /10/.test(v.profile ?? '')
  const level = v.level && v.level > 0 ? v.level : 0
  const hex = (n: number) => n.toString(16).padStart(2, '0').toUpperCase()
  const codec = v.codec === 'h264' ? 'avc1.' + (/high 10/i.test(v.profile ?? '') ? '6E00' : /main/i.test(v.profile ?? '') ? '4D40' : /baseline/i.test(v.profile ?? '') ? '42E0' : '6400') + hex(level || 40)
    : v.codec === 'hevc' ? `hvc1.${ten ? '2.4' : '1.6'}.L${level || 153}.B0`
      : v.codec === 'av1' ? `av01.0.${String(level || 12).padStart(2, '0')}M.${ten ? '10' : '08'}`
        : v.codec === 'vp9' ? `vp09.0${ten ? 2 : 0}.51.${ten ? '10' : '08'}` : null
  return codec && `video/mp4; codecs="${codec}${audio ? ', mp4a.40.2' : ''}"`
}

/** Precisa do conversor? Áudio que o navegador não toca, outra faixa para escolher ou legenda de texto dentro do arquivo. */
export const needsConversion = (p: Probe) => p.audio.some((a) => !PLAYABLE.test(a.codec)) || p.audio.length > 1 || p.subs.some(isTextSub)

export const probe = (url: string, headers: Record<string, string>) => nativeCall<Probe>('media.probe', { url, headers })

/** Junta a legenda nova à que já se tinha (depois de pular, a leitura recomeça de outro ponto). */
export function mergeCues(old: Cue[], text: string): Cue[] {
  const seen = new Map(old.map((c) => [c.start + '|' + c.text, c]))
  for (const c of parseSubtitles(text)) {
    // desenhos do formato ASS ("m 0 0 l 100 0 …") não são texto
    const clean = cleanCue(c.text)
    if (clean && !/^m\s+-?[\d.]+\s+-?[\d.]+\s+[lbm]\s/.test(clean)) seen.set(c.start + '|' + clean, { ...c, text: clean })
  }
  return [...seen.values()].sort((a, b) => a.start - b.start)
}

/** Segundos lidos à frente antes de parar, e guardados atrás antes de descartar. */
const AHEAD = 40, BEHIND = 20
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

type Options = {
  url: string; headers: Record<string, string>; info: Probe; mime: string; audio: number; sub: number; start: number
  /** mais um pedaço da legenda de dentro do arquivo (ASS ou WebVTT) */
  onSubtitle: (text: string) => void
  /** não deu para tocar por aqui */
  onFail: () => void
}

/** Toca a fonte convertida em {@code video}; devolve a função que desliga tudo. */
export function playConverted(video: HTMLVideoElement, o: Options): () => void {
  const ms = new MediaSource()
  const src = URL.createObjectURL(ms)
  let dead = false, sb: SourceBuffer, base = '', id = '', from = 0, abort = new AbortController()
  let seekTimer = 0, cueTimer = 0

  const fail = () => { if (!dead) o.onFail() }
  const idle = async () => { while (sb.updating) await new Promise<void>((r) => sb.addEventListener('updateend', () => r(), { once: true })) }
  const range = () => {
    const b = sb.buffered
    for (let i = 0; i < b.length; i++) if (video.currentTime >= b.start(i) - 0.3 && video.currentTime <= b.end(i) + 0.3) return { start: b.start(i), end: b.end(i) }
    return null
  }
  const drop = async (a: number, b: number) => { await idle(); if (b > a && ms.readyState !== 'closed') { sb.remove(a, b); await idle() } }

  async function append(chunk: Uint8Array, stop: AbortSignal) {
    for (let tries = 0; ; tries++) {
      await idle()
      if (dead || stop.aborted) return
      try { sb.appendBuffer(chunk as BufferSource); await idle(); return } catch (e) {
        // memória do vídeo cheia (4K): solta o que já passou e espera
        if ((e as DOMException)?.name !== 'QuotaExceededError' || tries > 120) throw e
        const start = sb.buffered.length ? sb.buffered.start(0) : 0
        const upTo = video.currentTime - (tries < 3 ? 10 : 3)
        if (upTo > start + 1) await drop(start, upTo)
        else await sleep(500)
      }
    }
  }

  /** Lê a partir de {@code t}; se a conexão cair no meio, continua de onde parou. */
  async function load(t: number, clear: boolean) {
    abort.abort()
    const mine = abort = new AbortController()
    from = t
    try {
      await idle()
      if (mine.signal.aborted || dead) return
      if (ms.readyState === 'open') sb.abort()   // esquece um pedaço incompleto da leitura anterior
      if (clear) await drop(0, Infinity)
      let at = t
      for (let failures = 0; !dead && !mine.signal.aborted;) {
        let settled = false, end = at
        try {
          const res = await fetch(`${base}?t=${at.toFixed(3)}`, { signal: mine.signal })
          if (!res.ok || !res.body) throw new Error('HTTP ' + res.status)
          const reader = res.body.getReader()
          for (;;) {
            while (!dead && !mine.signal.aborted && (range()?.end ?? 0) - video.currentTime > AHEAD) await sleep(300)
            const { done, value } = await reader.read()
            if (done || dead || mine.signal.aborted) break
            await append(value, mine.signal)
            if (video.error) return fail()
            const b = sb.buffered
            if (b.length) {
              end = Math.max(end, b.end(b.length - 1))
              // o começo real pode ficar um pouco depois do ponto pedido
              if (!settled && b.end(b.length - 1) - b.start(b.length - 1) > 0.5) {
                settled = true
                if (!range() && b.start(b.length - 1) > video.currentTime) video.currentTime = b.start(b.length - 1) + 0.01
              }
              if (video.currentTime - b.start(0) > BEHIND + 10) await drop(b.start(0), video.currentTime - BEHIND)
            }
          }
        } catch { /* conexão caiu: tenta de novo abaixo */ }
        if (dead || mine.signal.aborted) return
        if (end >= o.info.duration - 3 || (end > o.info.duration * 0.95 && end - at < 1)) { await idle(); if (ms.readyState === 'open') ms.endOfStream(); return }
        failures = end - at > 1 ? 0 : failures + 1
        if (failures >= 3) return fail()
        at = end
        if (ms.readyState === 'open') sb.abort()
        await sleep(500 * failures)
      }
    } catch { if (!mine.signal.aborted) fail() }
  }

  const onSeeking = () => {
    clearTimeout(seekTimer)
    // arrastando a linha do tempo, só o último ponto é pedido
    seekTimer = window.setTimeout(() => {
      if (dead || !sb || range()) return
      if (Math.abs(video.currentTime - from) < 0.5 && !sb.buffered.length) return   // já está a caminho
      load(video.currentTime, true)
    }, 150)
  }

  ms.addEventListener('sourceopen', async () => {
    URL.revokeObjectURL(src)
    try {
      sb = ms.addSourceBuffer(o.mime)
      ms.duration = o.info.duration
      const s = await nativeCall<{ id: string; url: string }>('media.convert', { url: o.url, headers: o.headers, audio: o.info.audio.length ? o.audio : null, sub: o.sub >= 0 ? o.sub : null, ass: isStyled(o.info.subs[o.sub]) })
      if (dead) return
      base = s.url; id = s.id
      from = o.start
      if (o.start > 0) video.currentTime = o.start
      video.addEventListener('seeking', onSeeking)
      load(o.start, false)
    } catch { fail() }
  }, { once: true })
  video.src = src

  if (o.sub >= 0) {
    let size = 0, busy = false
    cueTimer = window.setInterval(async () => {
      if (!id || busy) return
      busy = true
      try {
        const r = await nativeCall<{ size: number; text?: string }>('media.cues', { id, from: size })
        size = r.size
        if (r.text && !dead) o.onSubtitle(r.text)
      } catch { /* tenta de novo na próxima */ } finally { busy = false }
    }, 700)
  }

  return () => {
    dead = true
    abort.abort()
    clearTimeout(seekTimer)
    clearInterval(cueTimer)
    video.removeEventListener('seeking', onSeeking)
    nativeCall('media.close', {}).catch(() => undefined)
  }
}
