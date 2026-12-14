import { useRef, useState } from 'react'
import { api, type AddonInfo, type StreamsResult } from '../api'
import { useAsync } from '../hooks'

/**
 * Fontes dos addons consultadas um addon por vez, em paralelo: as de cada addon aparecem assim que ele responde, sem
 * esperar o mais lento (addons em servidores gratuitos podem levar meio minuto para acordar). O servidor guarda cada
 * resposta por alguns minutos, então reabrir o episódio ou pré-carregar o próximo deixa a lista imediata.
 */
export function useAddonStreams() {
  const addons = useAsync(() => api<AddonInfo[]>('/addons'), [])
  const sources = (addons.data ?? []).filter((a) => a.enabled && a.resources.includes('stream'))
  const [result, setResult] = useState<StreamsResult>()
  const [pending, setPending] = useState<string[]>([])
  const [error, setError] = useState<string | null>(null)
  const run = useRef(0)

  /** {@code query}: endereço da consulta já com os parâmetros do vídeo ("/addons/streams/for?source=…"). */
  const load = (query: string) => {
    const n = ++run.current
    const list = sources
    const parts = new Map<number, StreamsResult>()
    setError(null)
    setResult(undefined)
    setPending(list.map((a) => a.name))
    if (list.length === 0) { setResult({ type: '', ids: [], streams: [], errors: [], addons: 0 }); return }
    const merge = (): StreamsResult => {
      const done = list.map((a) => parts.get(a.id)).filter((r): r is StreamsResult => !!r)
      const first = done.find((r) => r.ids.length > 0)
      return {
        type: first?.type ?? '', ids: first?.ids ?? [],
        streams: done.flatMap((r) => r.streams), errors: done.flatMap((r) => r.errors),
        addons: done.reduce((t, r) => t + r.addons, 0),
      }
    }
    for (const a of list) {
      api<StreamsResult>(`${query}&addon=${a.id}`)
        .then((r) => { parts.set(a.id, r) })
        .catch((e) => { parts.set(a.id, { type: '', ids: [], streams: [], errors: [{ addon: a.name, message: (e as Error).message }], addons: 1 }) })
        .finally(() => {
          if (n !== run.current) return
          setPending((p) => p.filter((x) => x !== a.name))
          const merged = merge()
          // o mesmo erro em todos (episódio inválido, título sem id…): é do pedido, não dos addons
          if (parts.size === list.length && merged.streams.length === 0 && merged.errors.length === list.length
            && new Set(merged.errors.map((x) => x.message)).size === 1 && merged.ids.length === 0) {
            setError(merged.errors[0].message); setResult(undefined); return
          }
          setResult(merged)
        })
    }
  }

  /** Aquece o cache do servidor para um vídeo que provavelmente vem a seguir (o próximo episódio). */
  const prefetch = (query: string) => {
    for (const a of sources) api(`${query}&addon=${a.id}`).catch(() => { /* só aquecimento */ })
  }

  return { addons, hasStreams: sources.length > 0, result, pending, error, load, prefetch }
}
