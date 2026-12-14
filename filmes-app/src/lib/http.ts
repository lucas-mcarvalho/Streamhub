import { isNative, nativeCall } from './native'

export type HttpOptions = { method?: 'GET' | 'POST'; headers?: Record<string, string>; body?: string; timeout?: number }
type NativeHttp = { status: number; body: string }

/** Texto de uma URL: pelo Android no app (sem CORS), por fetch no navegador. */
export async function httpText(url: string, o: HttpOptions = {}): Promise<string> {
  const timeout = o.timeout ?? 15000
  if (isNative) {
    const r = await nativeCall<NativeHttp>('http', { url, method: o.method ?? 'GET', headers: o.headers ?? {}, body: o.body ?? null, timeout })
    if (r.status < 200 || r.status >= 300) throw new Error(httpError(r.status))
    return r.body
  }
  const ctl = new AbortController()
  const timer = setTimeout(() => ctl.abort(), timeout)
  try {
    const r = await fetch(url, { method: o.method ?? 'GET', headers: o.headers, body: o.body, signal: ctl.signal, credentials: 'omit', referrerPolicy: 'no-referrer' })
    if (!r.ok) throw new Error(httpError(r.status))
    return await r.text()
  } catch (e) {
    if (ctl.signal.aborted) throw new Error('Tempo esgotado')
    throw e
  } finally { clearTimeout(timer) }
}

function httpError(status: number) {
  if (status === 0) return 'Sem conexão'
  if (status === 404) return 'Não encontrado (404)'
  if (status === 429) return 'Muitas consultas seguidas: tente daqui a pouco'
  if (status >= 500) return `Servidor fora do ar (${status})`
  return 'HTTP ' + status
}

const memory = new Map<string, { until: number; data: Promise<unknown> }>()

/**
 * JSON de uma URL, com cache em memória por {@code ttl} ms (e no armazenamento do aparelho com {@code persist}, para
 * abrir rápido mesmo sem internet boa). Pedidos iguais ao mesmo tempo viram um só.
 */
export function getJson<T>(url: string, o: HttpOptions & { ttl?: number; persist?: boolean } = {}): Promise<T> {
  const key = (o.method ?? 'GET') + ' ' + url + (o.body ?? '')
  const now = Date.now()
  const hit = memory.get(key)
  if (hit && hit.until > now) return hit.data as Promise<T>
  if (o.persist && o.ttl) {
    try {
      const saved = JSON.parse(localStorage.getItem('cache:' + key) ?? 'null') as { until: number; data: T } | null
      if (saved && saved.until > now) {
        const p = Promise.resolve(saved.data)
        memory.set(key, { until: saved.until, data: p })
        return p
      }
    } catch { /* cache corrompido: busca de novo */ }
  }
  const p = httpText(url, o).then((t) => {
    let data: T
    try { data = JSON.parse(t) as T } catch { throw new Error('Resposta inválida (não é JSON)') }
    if (o.persist && o.ttl) {
      try { localStorage.setItem('cache:' + key, JSON.stringify({ until: Date.now() + o.ttl, data })) } catch { pruneCache() }
    }
    return data
  })
  if (o.ttl) {
    memory.set(key, { until: now + o.ttl, data: p })
    p.catch(() => memory.delete(key))
    if (memory.size > 400) memory.delete(memory.keys().next().value!)
  }
  return p
}

/** Armazenamento cheio: apaga o cache salvo (as preferências e listas ficam). */
function pruneCache() {
  for (let i = localStorage.length - 1; i >= 0; i--) {
    const k = localStorage.key(i)
    if (k?.startsWith('cache:')) localStorage.removeItem(k)
  }
}

export function postJson<T>(url: string, body: unknown, ttl = 0, persist = false): Promise<T> {
  return getJson<T>(url, { method: 'POST', body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, ttl, persist })
}
