/// <reference lib="webworker" />
import * as ort from 'onnxruntime-web/wasm'
import wasm from 'onnxruntime-web/ort-wasm-simd-threaded.wasm?url'
import model from './u2netp.onnx?url'
import { firm, judge } from './rule'

/**
 * Recorta o personagem da capa com o U²-Net leve (u2netp.onnx, Apache 2.0, de github.com/xuebinqin/U-2-Net), no próprio
 * aparelho e fora da linha da tela. Uma capa por vez.
 */
const N = 320
const MEAN = [0.485, 0.456, 0.406], STD = [0.229, 0.224, 0.225]
let session: Promise<ort.InferenceSession> | undefined
const bytes = async (url: string) => {
  const r = await fetch(url)
  if (!r.ok) throw new Error('arquivo do recorte: ' + r.status)
  return r.arrayBuffer()
}
async function load() {
  const [w, m] = await Promise.all([bytes(wasm), bytes(model)])
  ort.env.wasm.numThreads = 1
  ort.env.wasm.wasmBinary = w
  return ort.InferenceSession.create(m, { executionProviders: ['wasm'] })
}

async function cut(cover: Blob) {
  const s = await (session ??= load())
  const image = await createImageBitmap(cover)
  const small = new OffscreenCanvas(N, N).getContext('2d', { willReadFrequently: true })!
  small.imageSmoothingQuality = 'high'
  small.drawImage(image, 0, 0, N, N)
  const px = small.getImageData(0, 0, N, N), input = new Float32Array(3 * N * N)
  for (let i = 0; i < N * N; i++) for (let c = 0; c < 3; c++) input[c * N * N + i] = (px.data[i * 4 + c] / 255 - MEAN[c]) / STD[c]
  const out = await s.run({ [s.inputNames[0]]: new ort.Tensor('float32', input, [1, 3, N, N]) }, [s.outputNames[0]])
  const raw = out[s.outputNames[0]].data as Float32Array
  let lo = Infinity, hi = -Infinity
  for (const v of raw) { if (v < lo) lo = v; if (v > hi) hi = v }
  const mask = raw.map((v) => (v - lo) / (hi - lo + 1e-6))
  const top = judge(mask, N, N)
  if (top === null) return null
  for (let i = 0; i < N * N; i++) px.data[i * 4 + 3] = Math.round(firm(mask[i]) * 255)
  small.putImageData(px, 0, 0)
  const full = new OffscreenCanvas(image.width, image.height), c = full.getContext('2d')!
  c.imageSmoothingQuality = 'high'
  c.drawImage(small.canvas, 0, 0, full.width, full.height)
  c.globalCompositeOperation = 'source-in'
  c.drawImage(image, 0, 0)
  image.close()
  return { top, blob: await full.convertToBlob({ type: 'image/webp', quality: 0.9 }) }
}

self.onmessage = async (e: MessageEvent<Blob>) => {
  try { self.postMessage({ cut: await cut(e.data) }) } catch (x) { self.postMessage({ error: String(x) }) }
}
