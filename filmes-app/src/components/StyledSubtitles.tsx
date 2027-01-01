import { useEffect, useRef, useState, type RefObject } from 'react'
import JASSUB from 'jassub'
import { nativeCall } from '../lib/native'

type Source = { url: string; headers: Record<string, string>; fonts?: number[] } | null

/**
 * Legenda ASS desenhada pelo libass por cima do vídeo, como na versão web: cada frase no seu lugar e com o seu estilo, e as
 * fontes que vêm no arquivo. Devolve se está desenhando; false: o player mostra o texto simples.
 * @param element muda quando o <video> é recriado
 */
export function useStyledSubtitles(video: RefObject<HTMLVideoElement>, element: string, ass: string, delay: number, source: Source): boolean {
  const renderer = useRef<JASSUB>()
  const latest = useRef(ass)
  latest.current = ass
  const [failed, setFailed] = useState(false)
  const on = !!ass && !!element && !failed
  const fonts = source?.fonts?.join() ?? ''

  useEffect(() => {
    const v = video.current
    if (!on || !v) return
    const at = (name: string) => new URL('jassub/' + name, document.baseURI).href
    const fail = () => setFailed(true)
    let r: JASSUB, gone = false
    try {
      r = new JASSUB({
        video: v, subContent: latest.current, workerUrl: at('jassub-worker.js'), wasmUrl: at('jassub-worker.wasm'), modernWasmUrl: at('jassub-worker-modern.wasm'),
        availableFonts: { 'liberation sans': at('default.woff2') }, fallbackFont: 'liberation sans', useLocalFonts: false,
      })
    } catch { fail(); return }
    r.addEventListener('error', fail)
    renderer.current = r
    if (source?.fonts?.length) nativeCall<{ urls: string[] }>('media.fonts', source).then(({ urls }) => { if (!gone) urls.forEach((u) => r.addFont(u)) }).catch(() => undefined)
    return () => {
      gone = true
      r.removeEventListener('error', fail)
      const box = (r as unknown as { _canvasParent?: HTMLElement })._canvasParent
      r.destroy()
      box?.remove()   // o <video> antigo já pode ter saído da página
      renderer.current = undefined
    }
  }, [on, element, source?.url, fonts]) // eslint-disable-line react-hooks/exhaustive-deps

  // a legenda cresce enquanto o arquivo é lido
  useEffect(() => { if (ass) renderer.current?.setTrack(ass) }, [ass])
  useEffect(() => { const r = renderer.current as unknown as { timeOffset: number } | undefined; if (r) r.timeOffset = -delay }, [delay, on, element])
  return on
}
