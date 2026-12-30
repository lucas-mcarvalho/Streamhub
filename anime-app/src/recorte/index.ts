import { useEffect, useState } from 'react'
import { opened } from '../../../shared/opening'
import { reduced } from '../../../shared/motion'
import type { Anime } from '../lib/anilist'
import { isNative, nativeCall } from '../lib/native'

/** O personagem recortado da capa. {@code top}: até onde a moldura desce para ele passar dela. */
export type Cut = { src: string; top: number }
type Reply = { cut?: { top: number; blob: Blob } | null; error?: string }

/** muda quando o modelo ou a regra mudam: os recortes antigos deixam de valer */
const CACHE = 'recorte-1'
const KEEP = 150
const known = new Map<string, Cut | null>()
const key = (id: number, cover: string) => `/recorte/${id}?${encodeURIComponent(cover)}`

const store = async () => { try { return await caches.open(CACHE) } catch { return undefined } }
const settle = (cover: string, c: { top: number; blob: Blob } | null) => known.set(cover, c && { top: c.top, src: URL.createObjectURL(c.blob) })

/** A capa pela ponte nativa: a resposta guardada pelo servidor da AniList às vezes vem sem CORS e o fetch não a lê. */
async function read(cover: string) {
  if (!isNative) return (await fetch(cover)).blob()
  const { data } = await nativeCall<{ data: string }>('image', { url: cover })
  return new Blob([Uint8Array.from(atob(data), (c) => c.charCodeAt(0))])
}

/**
 * Recorta as capas que faltam, na ordem dada, uma de cada vez e em segundo plano. O resultado (inclusive "não ficou
 * bom") fica guardado por anime. Sem suporte no aparelho, nada muda: a capa só inclina.
 */
async function work(items: Anime[], stopped: () => boolean, changed: () => void) {
  const box = await store()
  const left: Anime[] = []
  for (const a of items) {
    if (known.has(a.cover!)) continue
    // o cache pode não abrir (acontece quando o WebView se atualiza): aí a capa é recortada de novo
    const hit = await box?.match(key(a.id, a.cover!)).catch(() => undefined)
    if (!hit) { left.push(a); continue }
    const top = Number(hit.headers.get('x-top'))
    settle(a.cover!, top ? { top, blob: await hit.blob() } : null)
    changed()
  }
  if (!left.length || stopped() || typeof OffscreenCanvas === 'undefined' || ((navigator as { deviceMemory?: number }).deviceMemory ?? 4) < 2) return
  // depois da abertura e com a tela parada, para não disputar com o carregamento
  await opened
  await new Promise((r) => setTimeout(r, 2500))
  if (stopped()) return
  const worker = new Worker(new URL('./worker.ts', import.meta.url), { type: 'module' })
  try {
    for (const a of left) {
      while (document.hidden && !stopped()) await new Promise((r) => setTimeout(r, 1000))
      if (stopped()) return
      const cover = await read(a.cover!).catch(() => undefined)
      if (!cover) continue
      const r = await new Promise<Reply>((ok, no) => {
        const late = setTimeout(() => no(new Error('recorte demorou')), 60000)
        worker.onmessage = (e: MessageEvent<Reply>) => { clearTimeout(late); ok(e.data) }
        worker.onerror = () => { clearTimeout(late); no(new Error('recorte indisponível')) }
        worker.postMessage(cover)
      })
      if (r.error !== undefined) { console.warn(r.error); continue }
      settle(a.cover!, r.cut ?? null)
      changed()
      await box?.put(key(a.id, a.cover!), new Response(r.cut?.blob ?? null, { headers: { 'x-top': String(r.cut?.top ?? 0) } })).catch(() => undefined)
    }
    const all = (await box?.keys().catch(() => [])) ?? []
    await Promise.all(all.slice(0, Math.max(0, all.length - KEEP)).map((k) => box!.delete(k)))
  } catch (e) { console.warn(e) } finally { worker.terminate() }
}

/** Os recortes prontos, por endereço da capa. */
export function useCuts(items: Anime[]) {
  const [, redraw] = useState(0)
  const covers = items.map((a) => a.cover).join()
  useEffect(() => {
    if (!covers || reduced()) return
    let off = false
    work(items, () => off, () => { if (!off) redraw((n) => n + 1) }).catch(() => undefined)
    return () => { off = true }
  }, [covers]) // eslint-disable-line react-hooks/exhaustive-deps
  return known
}
