/**
 * O recorte presta? Só a parte que sai da moldura (a cabeça) aparece solta; o resto fica em cima da própria capa. Então
 * é ela que precisa estar nítida, ser de uma figura só e não encostar nos lados. {@code mask}: 0 a 1, linha por linha.
 * Devolve até onde a moldura desce (fração da altura), ou null: a capa apenas inclina.
 */
export function judge(mask: ArrayLike<number>, w: number, h: number): number | null {
  const on = (x: number, y: number) => mask[y * w + x] > 0.5
  let area = 0, first = -1
  for (let y = 0; y < h; y++) {
    let n = 0
    for (let x = 0; x < w; x++) if (on(x, y)) n++
    area += n
    if (first < 0 && n > w * 0.03) first = y
    // cortada pela borda de cima: sairia da moldura com a cabeça reta
    if (y === 0 && n > w * 0.02) return null
  }
  area /= w * h
  if (area < 0.05 || area > 0.75 || first < 0 || first > h * 0.3) return null
  const top = Math.min(0.42, first / h + 0.14), end = Math.round(top * h)

  let solid = 0, vague = 0, left = 0, right = 0
  const columns = new Set<number>()
  for (let y = Math.max(0, first - Math.round(h * 0.04)); y < end; y++) for (let x = 0; x < w; x++) {
    const v = mask[y * w + x]
    if (v > 0.5) { solid++; columns.add(x); if (x < w * 0.03) left++; if (x >= w * 0.97) right++ }
    if (v > 0.2 && v < 0.8) vague++
  }
  let foot = 0
  for (let x = 0; x < w; x++) if (on(x, end)) foot++
  const edge = (Math.max(left, right) / Math.max(1, end - first)) / Math.ceil(w * 0.03)
  if (vague / Math.max(1, solid) > 0.45 || columns.size > w * 0.75 || foot < w * 0.08 || edge > 0.2) return null

  // uma figura só: o maior pedaço ligado é quase tudo
  const seen = new Uint8Array(w * h), stack: number[] = []
  let biggest = 0
  for (let i = 0; i < w * h; i++) {
    if (seen[i] || !(mask[i] > 0.5)) continue
    let n = 0
    seen[i] = 1; stack.push(i)
    while (stack.length) {
      const p = stack.pop()!, x = p % w
      n++
      for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w]) if (q >= 0 && q < w * h && !seen[q] && mask[q] > 0.5) { seen[q] = 1; stack.push(q) }
    }
    biggest = Math.max(biggest, n)
  }
  return biggest / (area * w * h) > 0.75 ? top : null
}

/** Firma a borda do recorte: o modelo devolve uma transição larga demais. */
export const firm = (v: number) => { const t = Math.max(0, Math.min(1, (v - 0.35) / 0.3)); return t * t * (3 - 2 * t) }
