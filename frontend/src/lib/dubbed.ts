import type { LibraryFile } from '../api'

/** Episódio em MKV já dublado que o servidor prepara (POST /addons/dubbed). */
export type DubExport = {
  id: string; title: string; state: 'QUEUED' | 'DOWNLOADING' | 'SYNCING' | 'MUXING' | 'DONE' | 'FAILED' | 'CANCELLED'
  message: string; progress: number; downloaded: number; size: number; destination: string; libraryId?: string | null; created: string
}
export const dubStep: Record<DubExport['state'], string> = {
  QUEUED: 'Na fila', DOWNLOADING: 'Baixando', SYNCING: 'Sincronizando', MUXING: 'Montando o MKV', DONE: 'Pronto', FAILED: 'Falhou', CANCELLED: 'Cancelado',
}
export const running = (d: DubExport) => d.state !== 'DONE' && d.state !== 'FAILED' && d.state !== 'CANCELLED'

/** Arquivo que este recurso gera (o áudio principal já é o português). */
export const isDubbedFile = (name: string) => /\[Dublado\](?: \(\d+\))?\.mkv$/i.test(name)

const norm = (s: string) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim()

/**
 * Arquivos da biblioteca que são este vídeo: a pasta ou o nome começa com um dos nomes do título e o episódio confere
 * (a temporada também, quando os dois lados a informam). Os que já foram dublados aqui ficam de fora.
 */
export function libraryMatches(files: LibraryFile[], titles: string[], season?: number | null, episode?: number | null): LibraryFile[] {
  const names = titles.map(norm).filter((t) => t.length > 1)
  const starts = (text: string) => names.some((n) => text === n || text.startsWith(n + ' '))
  return files.filter((f) => !isDubbedFile(f.name) && (starts(norm(f.group)) || starts(norm(f.name)))
    && (episode == null ? f.episode == null : f.episode === episode && (season == null || f.season == null || f.season === season)))
}
