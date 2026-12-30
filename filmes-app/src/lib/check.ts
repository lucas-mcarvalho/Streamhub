import { isNative, nativeCall } from './native'
import { httpText } from './http'
import type { Source } from './addons'

/**
 * Verificação antes de tocar: o Android baixa alguns segundos da fonte (velocidade, tempo de resposta, se dá para
 * pular trechos) e lê o vídeo (resolução, taxa de bits e duração reais). Com isso o app diz se a fonte aguenta tocar
 * sem parar e se a qualidade é mesmo a anunciada.
 */

export type Verdict = 'ESTAVEL' | 'ATENCAO' | 'INSTAVEL' | 'OFFLINE'
export type Check = {
  verdict: Verdict; headline: string; issues: string[]; notes: string[]
  mbps?: number; needMbps?: number; ttfbMs?: number; seekable?: boolean
  width?: number; height?: number; real?: number; claimed?: number; bitrateMbps?: number; duration?: number
  tier?: 'ALTA' | 'BOA' | 'MEDIA' | 'BAIXA'; tierNote?: string
}

type Speed = {
  ok: boolean; status: number; error?: string; ttfbMs: number; bytes: number; ms: number; total?: number; ranged: boolean; mime?: string
  seekOk?: boolean; width?: number; height?: number; bitrate?: number; durationMs?: number
}

export const HEADLINE: Record<Verdict, string> = { ESTAVEL: 'Fonte estável', ATENCAO: 'Fonte com ressalvas', INSTAVEL: 'Fonte instável', OFFLINE: 'Fonte fora do ar' }
const mbpsText = (v: number) => v.toFixed(1).replace('.', ',') + ' Mb/s'

/** Classe da resolução pelo tamanho da imagem (1920 × 800, de filme largo, ainda é 1080p). */
export function resolutionClass(w: number, h: number) {
  if (w >= 3200 || h >= 1800) return 2160
  if (w >= 2300 || h >= 1300) return 1440
  if (w >= 1700 || h >= 900) return 1080
  if (w >= 1100 || h >= 650) return 720
  if (w >= 800 || h >= 440) return 480
  return h
}

const efficiency = (codec?: string) => (/hevc|265|av1|vp9/i.test(codec ?? '') ? 1.5 : 1)

/** Qualidade da imagem pela resolução e pela taxa de bits, medida para filmes e séries (HEVC/AV1 guardam a mesma imagem em menos bits). */
export function tier(res: number, mbps?: number, codec?: string): [Check['tier'], string] | [undefined, undefined] {
  if (!res) return [undefined, undefined]
  if (!mbps) return [res >= 1080 ? 'BOA' : res >= 720 ? 'MEDIA' : 'BAIXA', 'Avaliada só pela resolução.']
  const eff = mbps * efficiency(codec)
  // limites para imagem real (grão, sombras e movimento pedem mais bits que o anime): 1080p H.264 de streaming fica
  // entre 5 e 10 Mb/s; um Blu-ray, de 20 a 40
  const t = res >= 2160 ? [8, 16, 30] : res >= 1440 ? [5, 9, 16] : res >= 1080 ? [3, 5.5, 10] : res >= 720 ? [1.5, 3, 5] : [0.7, 1.4, 2.5]
  const name = res + 'p'
  if (eff < t[0]) return ['BAIXA', `Muito comprimido para ${name}: blocos e borrões em cenas escuras ou rápidas.`]
  if (eff < t[1]) return ['MEDIA', `Compressão alta para ${name}: boa no celular, com perda de detalhes na TV.`]
  if (eff < t[2]) return ['BOA', `Boa taxa de bits para ${name}.`]
  return ['ALTA', `Taxa de bits alta para ${name}: imagem perto da original.`]
}

/**
 * Junta o teste da conexão e a leitura do vídeo num veredito. Exportada para os testes. {@code runtimeMin}: duração
 * esperada (do catálogo), para estimar a taxa de bits quando o vídeo não informa.
 */
export function judge(sp: Speed, s: Pick<Source, 'resolution' | 'codec' | 'sizeBytes'>, runtimeMin?: number, hls = false): Check {
  if (!sp.ok) {
    return { verdict: 'OFFLINE', headline: HEADLINE.OFFLINE, issues: [`A fonte não respondeu${sp.error ? ` (${sp.error})` : sp.status ? ` (HTTP ${sp.status})` : ''}. Escolha outra.`], notes: [] }
  }
  let level = 0
  const issues: string[] = []
  const notes: string[] = []
  const mbps = sp.ms > 0 && sp.bytes > 0 ? (sp.bytes * 8) / (sp.ms / 1000) / 1e6 : undefined
  const duration = sp.durationMs ? sp.durationMs / 1000 : runtimeMin ? runtimeMin * 60 : undefined
  const size = sp.total ?? s.sizeBytes
  let bitrate = sp.bitrate ? sp.bitrate / 1e6 : undefined
  if (!bitrate && size && duration) bitrate = (size * 8) / duration / 1e6
  const need = bitrate ? bitrate * 1.2 : undefined   // picos passam da média: 20% de folga

  if (hls) notes.push('Transmissão em partes (HLS): medida baixando um trecho real do vídeo.')
  if (mbps != null && need) {
    const r = mbps / need
    if (r < 1) { level = 2; issues.push(`A fonte entrega ${mbpsText(mbps)} e o vídeo precisa de cerca de ${mbpsText(need)}: deve parar para carregar.`) }
    else if (r < 1.5) { level = Math.max(level, 1); issues.push(`Velocidade no limite: ${mbpsText(mbps)} para um vídeo de ${mbpsText(need)}.`) }
  } else if (mbps != null && mbps < 4) { level = Math.max(level, 1); issues.push(`Velocidade baixa (${mbpsText(mbps)}).`) }
  if (sp.ttfbMs > 5000) { level = Math.max(level, 1); issues.push(`A fonte demora ${(sp.ttfbMs / 1000).toFixed(1).replace('.', ',')} s para responder: o início e os saltos vão demorar.`) }
  if (!sp.ranged) { level = Math.max(level, 1); issues.push('A fonte não permite pular trechos: avançar o vídeo pode demorar ou recomeçar.') }
  else if (sp.seekOk === false) { level = Math.max(level, 1); issues.push('Pular para o meio do vídeo falhou no teste.') }

  const real = sp.width && sp.height ? resolutionClass(sp.width, sp.height) : undefined
  const claimed = s.resolution || undefined
  if (real && claimed && real < claimed) {
    level = Math.max(level, 1)
    issues.push(`O addon anuncia ${claimed}p, mas o vídeo é ${real}p (${sp.width}×${sp.height}).`)
  }
  const [t, tNote] = tier(real ?? claimed ?? 0, bitrate, s.codec)
  if (real && real >= 1080 && t === 'BAIXA') {
    level = Math.max(level, 1)
    issues.push(`É ${real}p, mas com tão pouca informação por segundo a imagem fica como a de um vídeo menor (comprimido demais ou ampliado).`)
  }
  if (!real && !hls) notes.push('Não deu para ler a resolução antes de tocar: o player confere ao abrir.')
  if (s.codec === 'HEVC') notes.push('HEVC (H.265): o celular decodifica pelo hardware na maioria dos aparelhos recentes.')
  const verdict: Verdict = level === 0 ? 'ESTAVEL' : level === 1 ? 'ATENCAO' : 'INSTAVEL'
  return {
    verdict, headline: HEADLINE[verdict], issues, notes, mbps, needMbps: need, ttfbMs: sp.ttfbMs, seekable: sp.ranged,
    width: sp.width, height: sp.height, real, claimed, bitrateMbps: bitrate, duration, tier: t, tierNote: tNote,
  }
}

const cache = new Map<string, Check>()

/** Velocidade medida contra a que o vídeo precisa (1 = o necessário). Sem saber a do vídeo, vale o mínimo de 4 Mb/s do veredito. */
export const ratioOf = (mbps?: number, need?: number) => (mbps == null ? undefined : mbps / (need || 4))

/** O teste em andamento conta quanto já baixou: a barra da fonte anda com a medição, nunca sozinha. */
async function measure(args: Record<string, unknown>, need: number | undefined, onSpeed?: (ratio: number) => void): Promise<Speed> {
  const id = 's' + Math.random().toString(36).slice(2)
  const timer = onSpeed && setInterval(() => {
    nativeCall<{ bytes?: number; ms?: number }>('speed.progress', { id })
      .then((p) => { if (p.bytes && p.ms && p.ms > 120) onSpeed(ratioOf((p.bytes * 8) / (p.ms / 1000) / 1e6, need)!) }).catch(() => undefined)
  }, 240)
  try { return await nativeCall<Speed>('speed', { ...args, id }) } finally { clearInterval(timer) }
}
export const cachedCheck = (key: string) => cache.get(key)

/** Lê uma playlist HLS: a melhor qualidade (se houver várias), os trechos e a duração. Exportada para os testes. */
export function parseM3u8(text: string, base: string) {
  const lines = text.split(/\r?\n/).map((l) => l.trim())
  const abs = (u: string) => new URL(u, base).toString()
  const variants: { url: string; bandwidth: number; width?: number; height?: number }[] = []
  const segments: { url: string; duration: number }[] = []
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i]
    if (l.startsWith('#EXT-X-STREAM-INF')) {
      const bw = Number(/BANDWIDTH=(\d+)/.exec(l)?.[1] ?? 0)
      const res = /RESOLUTION=(\d+)x(\d+)/.exec(l)
      const next = lines.slice(i + 1).find((x) => x && !x.startsWith('#'))
      if (next) variants.push({ url: abs(next), bandwidth: bw, width: res ? Number(res[1]) : undefined, height: res ? Number(res[2]) : undefined })
    } else if (l.startsWith('#EXTINF:')) {
      const next = lines.slice(i + 1).find((x) => x && !x.startsWith('#'))
      if (next) segments.push({ url: abs(next), duration: parseFloat(l.slice(8)) || 0 })
    }
  }
  variants.sort((a, b) => b.bandwidth - a.bandwidth)
  return { variants, segments, vod: lines.includes('#EXT-X-ENDLIST'), duration: segments.reduce((t, x) => t + x.duration, 0) }
}

/** HLS: playlist → melhor qualidade → um trecho do começo do vídeo, baixado inteiro (velocidade e taxa de bits reais). */
async function hlsSpeed(s: Source, onSpeed?: (ratio: number) => void): Promise<Speed> {
  const t0 = performance.now()
  let url = s.url!
  let pl = parseM3u8(await httpText(url, { headers: s.headers, timeout: 15000 }), url)
  const ttfbMs = performance.now() - t0
  const best = pl.variants[0]
  if (best) { url = best.url; pl = parseM3u8(await httpText(url, { headers: s.headers, timeout: 15000 }), url) }
  // pula os primeiros trechos (abertura de logo, às vezes mais leve que o resto)
  const seg = pl.segments[Math.min(3, Math.max(0, pl.segments.length - 2))]
  if (!seg) return { ok: false, status: 0, error: 'playlist vazia', ttfbMs, bytes: 0, ms: 0, ranged: false }
  const sp = await measure({ url: seg.url, headers: s.headers, maxBytes: 64 << 20, maxMs: 6000, probe: !best?.height }, best?.bandwidth ? (best.bandwidth / 1e6) * 1.2 : undefined, onSpeed)
  const size = sp.total ?? sp.bytes
  const bitrate = best?.bandwidth || (seg.duration > 0 && size ? (size * 8) / seg.duration : undefined)
  return {
    ...sp, ttfbMs, ranged: pl.vod, seekOk: pl.vod, total: undefined, bitrate,
    width: best?.width ?? sp.width, height: best?.height ?? sp.height, durationMs: pl.duration ? pl.duration * 1000 : sp.durationMs,
  }
}

export async function checkSource(s: Source, runtimeMin?: number, onSpeed?: (ratio: number) => void): Promise<Check> {
  const hit = cache.get(s.key)
  if (hit) return hit
  const hls = /\.m3u8($|[?&#])|[?&][^=]*=\.m3u8/i.test(s.url ?? '')
  let sp: Speed
  if (isNative) {
    sp = hls ? await hlsSpeed(s, onSpeed).catch((e) => ({ ok: false, status: 0, error: (e as Error).message, ttfbMs: 0, bytes: 0, ms: 0, ranged: false }))
      : await measure({ url: s.url, headers: s.headers, maxBytes: 16 << 20, maxMs: 4000, probe: true }, s.sizeBytes && runtimeMin ? ((s.sizeBytes * 8) / (runtimeMin * 60) / 1e6) * 1.2 : undefined, onSpeed)
  } else {
    // navegador (desenvolvimento): só o tempo de resposta, sem ler o vídeo
    const t0 = performance.now()
    try {
      const r = await fetch(s.url!, { headers: { ...s.headers, Range: 'bytes=0-1048575' } })
      const buf = await r.arrayBuffer()
      const ms = performance.now() - t0
      sp = { ok: r.ok, status: r.status, ttfbMs: ms, bytes: buf.byteLength, ms, ranged: r.status === 206, mime: r.headers.get('content-type') ?? undefined }
    } catch (e) { sp = { ok: false, status: 0, error: (e as Error).message, ttfbMs: 0, bytes: 0, ms: 0, ranged: false } }
  }
  const c = judge(sp, s, runtimeMin, hls)
  cache.set(s.key, c)
  return c
}
