/** Leitura de legendas .srt, .vtt e .ass para o player do computador. */
export type Cue = { start: number; end: number; text: string }

const seconds = (t: string) => {
  const p = t.trim().replace(',', '.').split(':').map(Number)
  return p.reduce((total, n) => total * 60 + n, 0)
}

/** Tira marcações (<i>, {\an8}) e troca as quebras do formato ASS por linhas. */
export const cleanCue = (text: string) => text.replace(/\{\\[^}]*\}/g, '').replace(/<[^>]*>/g, '').replace(/\\[Nn]/g, '\n').replace(/\\h/g, ' ').trim()

/** Legenda no formato ASS: tem estilos e posição própria para cada frase (falas, placas, letreiros). */
export const isAss = (text: string) => /^\uFEFF?\s*\[Script Info\]/i.test(text)

export function parseSubtitles(raw: string): Cue[] {
  const text = raw.replace(/\r/g, '')
  const cues: Cue[] = []
  if (isAss(text)) {
    for (const line of text.split('\n')) {
      if (!line.startsWith('Dialogue:')) continue
      const f = line.slice(9).split(',')
      if (f.length < 10) continue
      cues.push({ start: seconds(f[1]), end: seconds(f[2]), text: cleanCue(f.slice(9).join(',')) })
    }
  } else {
    for (const block of text.split(/\n{2,}/)) {
      const lines = block.split('\n')
      const at = lines.findIndex((l) => l.includes('-->'))
      if (at < 0) continue
      const [from, to] = lines[at].split('-->')
      cues.push({ start: seconds(from), end: seconds(to.trim().split(/\s+/)[0]), text: cleanCue(lines.slice(at + 1).join('\n')) })
    }
  }
  return cues.filter((c) => c.text && c.end > c.start).sort((a, b) => a.start - b.start)
}

/** As frases de agora, como na web: falas simultâneas ficam, repetidas saem. Atraso positivo mostra a legenda depois. */
export function subtitleAt(cues: Cue[], videoTime: number, delay = 0): string {
  const at = videoTime - delay
  const active: string[] = []
  for (const c of cues) {
    if (c.start > at) break
    if (at < c.end && !active.includes(c.text)) active.push(c.text)
  }
  return active.join('\n')
}

/** Junta dois pedaços da mesma legenda ASS (a leitura recomeça a cada pulo): um cabeçalho só e cada frase uma vez. */
export function mergeAss(old: string, text: string): string {
  const head: string[][] = [], events = new Set<string>()
  for (const part of [old, text]) {
    const lines = part.replace(/\r/g, '').split('\n').filter((l) => l.trim())
    head.push(lines.filter((l) => !l.startsWith('Dialogue:')))
    lines.forEach((l) => { if (l.startsWith('Dialogue:')) events.add(l) })
  }
  return [...(head[1].length >= head[0].length ? head[1] : head[0]), ...events].join('\n') + '\n'
}
