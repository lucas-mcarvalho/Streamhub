import { ADDONS_KEY, OFFERED, SUGGESTED, reinstalls, type Addon } from './addons'
import { nativeCall } from './native'
import { HISTORY_KEY, LIST_KEY, SETTINGS_KEY, WATCHED_KEY, load, type Progress, type Saved } from './store'
import { TORBOX_KEY, torboxKey } from './torbox'

/**
 * Backup dos dados do app: Minha lista, histórico, progresso, episódios vistos, ajustes e addons. O arquivo é gravado e
 * lido pelo Android (Backup.kt); aqui os dados são reunidos e, ao recuperar, juntados com os que já estão no app.
 *
 * A chave do TorBox e os links de addon que levam chave ficam de fora, porque outros apps podem ler o arquivo.
 */

const APP = ADDONS_KEY.split('.')[0]
/** Cada app web guarda tudo com o próprio nome na frente; "pos:" e "sourceMarks" são o progresso e as fontes marcadas. */
const belongs = (k: string) => (k.startsWith(APP + '.') || k.startsWith('pos:') || k === 'sourceMarks') &&
  k !== TORBOX_KEY && k !== `${APP}.welcomed` && !k.startsWith(`${APP}.update.`)

type Missing = { id: string; name: string }
export type BackupData = { prefs: Record<string, string>; missing: Missing[] }
export type BackupStatus = { savedAt: number; error?: string | null; needsPermission: boolean }
/** O que voltou: títulos na lista ou no histórico, e os addons que a pessoa precisa adicionar de novo. */
export type Restored = { titles: number; addAgain: string[] }

// ------------------------------------------------------------------ chaves nos links

const decode = (s: string) => { try { return decodeURIComponent(s) } catch { return s } }
/** Configurações conhecidas que não são segredo (as do Torrentio). */
const PLAIN_OPTION = /^(providers|sort|qualityfilter|language|limit|sizefilter)=[\w.,+-]*$/i
const plainSegment = (s: string) => /^[a-z.-]{1,20}$/i.test(s) || /^v?\d{1,3}(\.\d{1,3})*$/.test(s) ||
  /^\{"language":"[\w-]{2,5}"\}$/.test(s) || s.split('|').every((o) => PLAIN_OPTION.test(o))
const segments = (url: string) => url.replace(/^\w+:\/\/[^/]*\/?/, '').split('/').filter((s) => s && s !== 'manifest.json').map(decode)

/** O link não leva chave nem conta: é de uma sugestão do app ou só tem partes conhecidas. Na dúvida, fica de fora. */
export function plainUrl(url: string) {
  if (SUGGESTED.some((s) => s.url === url)) return true
  return !/^\w+:\/\/[^/]*@/.test(url) && !/[?#]/.test(url) && segments(url).every(plainSegment)
}

/** Os pedaços de um link com chave que não podem aparecer em nenhum outro dado do backup. */
function secretsOf(url: string) {
  return segments(url).filter((s) => !plainSegment(s))
    .flatMap((s) => [s, encodeURIComponent(s), ...s.split('|').filter((o) => !PLAIN_OPTION.test(o)).map((o) => o.slice(o.indexOf('=') + 1))])
    .filter((s) => s.length >= 6)
}

// ------------------------------------------------------------------ reunir

export function collect(): BackupData | null {
  const keys = Array.from({ length: localStorage.length }, (_, i) => localStorage.key(i)!).filter(belongs).sort()
  if (!load<Saved[]>(LIST_KEY, []).length && !Object.keys(load<Record<string, Progress>>(HISTORY_KEY, {})).length) return null
  const addons = load<Addon[]>(ADDONS_KEY, [])
  const secret = addons.filter((a) => !plainUrl(a.url))
  const hidden = [torboxKey(), ...secret.flatMap((a) => secretsOf(a.url))].filter((s) => s.length >= 6).sort((a, b) => b.length - a.length)
  const prefs: Record<string, string> = {}
  for (const k of keys) {
    let v = localStorage.getItem(k) ?? ''
    if (k === ADDONS_KEY) v = JSON.stringify(addons.filter((a) => plainUrl(a.url)))
    else if (k.startsWith(`${APP}.lastAddon:`)) { const url = load<string>(k, ''); if (!url || !plainUrl(url)) continue }
    for (const s of hidden) v = v.split(s).join('')
    prefs[k] = v
  }
  return { prefs, missing: secret.map((a) => ({ id: a.manifest.id, name: a.manifest.name })) }
}

// ------------------------------------------------------------------ juntar

const parse = <T>(raw: string | undefined, fallback: T): T => { try { return raw == null ? fallback : (JSON.parse(raw) ?? fallback) as T } catch { return fallback } }

/** Junta o backup com o que já está no app; nada é apagado. Depois é preciso recarregar a página. */
export function merge(data: BackupData): Restored {
  const p = Object.fromEntries(Object.entries(data.prefs ?? {}).filter(([k, v]) => belongs(k) && typeof v === 'string'))
  const missing = data.missing ?? []
  const put = (k: string, v: unknown) => localStorage.setItem(k, JSON.stringify(v))

  const list = new Map<string, Saved>()
  for (const s of [...load<Saved[]>(LIST_KEY, []), ...parse<Saved[]>(p[LIST_KEY], [])]) if (!list.has(s.ref)) list.set(s.ref, s)
  put(LIST_KEY, [...list.values()].sort((a, b) => b.added - a.added))

  const history = { ...parse<Record<string, Progress>>(p[HISTORY_KEY], {}) }
  for (const h of Object.values(load<Record<string, Progress>>(HISTORY_KEY, {}))) if (!(history[h.ref]?.updated > h.updated)) history[h.ref] = h
  put(HISTORY_KEY, history)

  const watched = { ...load<Record<string, number[]>>(WATCHED_KEY, {}) }
  for (const [ref, eps] of Object.entries(parse<Record<string, number[]>>(p[WATCHED_KEY], {}))) watched[ref] = [...new Set([...(watched[ref] ?? []), ...eps])]
  put(WATCHED_KEY, watched)

  put(SETTINGS_KEY, { ...load(SETTINGS_KEY, {}), ...parse(p[SETTINGS_KEY], {}) })

  if (p.sourceMarks) put('sourceMarks', { ...parse(p.sourceMarks, {}), ...load('sourceMarks', {}) })

  // addons: os do backup, na ordem dele; os que a pessoa tinha removido (já oferecidos e ausentes) não voltam
  if (p[ADDONS_KEY]) {
    const saved = parse<Addon[]>(p[ADDONS_KEY], [])
    const back = missing.map(reinstalls).filter((x): x is string => !!x)
    const offered = parse<string[]>(p[OFFERED], []).filter((id) => !back.includes(id))
    const now = load<Addon[]>(ADDONS_KEY, [])
    const extra = now.filter((a) => !saved.some((s) => s.url === a.url) &&
      (missing.some((m) => m.id === a.manifest.id) || !(offered.includes(a.manifest.id) || offered.includes('web:' + a.manifest.id))))
    put(ADDONS_KEY, [...saved, ...extra])
    // os de link pessoal que o próprio app sabe instalar voltam na próxima abertura
    put(OFFERED, offered)
  }

  const own = [LIST_KEY, HISTORY_KEY, WATCHED_KEY, SETTINGS_KEY, ADDONS_KEY, OFFERED, 'sourceMarks']
  for (const [k, v] of Object.entries(p)) if (!own.includes(k) && !(k.startsWith('pos:') ? load(k, 0) > 0 : localStorage.getItem(k) != null)) localStorage.setItem(k, v)
  localStorage.setItem(`${APP}.welcomed`, '1')
  return {
    titles: new Set([...parse<Saved[]>(p[LIST_KEY], []).map((s) => s.ref), ...Object.keys(parse<Record<string, Progress>>(p[HISTORY_KEY], {}))]).size,
    addAgain: missing.filter((m) => !reinstalls(m)).map((m) => m.name),
  }
}

// ------------------------------------------------------------------ operações do Android

/** Chamada pelo Android ao sair do app. App vazio não grava nada. */
export async function autoBackup(): Promise<BackupStatus | null> {
  const data = collect()
  return data && nativeCall<BackupStatus>('backup.auto', { data })
}

export const backupStatus = () => nativeCall<BackupStatus>('backup.status', {})

/** Android 10 e anteriores: pede a permissão de armazenamento (sem {@code force}, uma vez, e só com algo para salvar). */
export async function askPermission(force = false) {
  if (force || collect()) return nativeCall<BackupStatus>('backup.permission', { force })
}

/** Salva uma cópia no lugar escolhido. Devolve false se a pessoa desistiu. */
export async function exportBackup() {
  const data = collect()
  if (!data) throw new Error('Ainda não há nada para salvar: a lista e o histórico estão vazios.')
  return (await nativeCall<{ ok: boolean }>('backup.export', { data })).ok
}

const RESULT = 'backup.restored'

/** Escolhe o arquivo, junta os dados e recarrega o app; o resultado aparece depois ({@link takeRestored}). */
export async function restoreBackup() {
  const file = await nativeCall<{ data?: BackupData }>('backup.open', {})
  if (!file.data) return
  sessionStorage.setItem(RESULT, JSON.stringify(merge(file.data)))
  // já: uma instalação de addons em andamento gravaria por cima do que voltou
  location.reload()
}

export function takeRestored(): Restored | null {
  const raw = sessionStorage.getItem(RESULT)
  sessionStorage.removeItem(RESULT)
  return parse<Restored | null>(raw ?? undefined, null)
}
