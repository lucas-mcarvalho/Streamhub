/** Leitura de legendas .srt, .vtt e .ass para o player do computador. */
export type Cue = { start: number; end: number; text: string }

const seconds = (t: string) => {
  const p = t.trim().replace(',', '.').split(':').map(Number)
  return p.reduce((total, n) => total * 60 + n, 0)
}

/** Tira marcações (<i>, {\an8}) e troca as quebras do formato ASS por linhas. */
export const cleanCue = (text: string) => text.replace(/\{\\[^}]*\}/g, '').replace(/<[^>]*>/g, '').replace(/\\[Nn]/g, '\n').replace(/\\h/g, ' ').trim()

export function parseSubtitles(raw: string): Cue[] {
  const text = raw.replace(/\r/g, '')
  const cues: Cue[] = []
  if (/^\s*\[Script Info\]/i.test(text)) {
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
