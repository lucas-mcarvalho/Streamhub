import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { AudioLines, ExternalLink, Loader2, Play, RefreshCw } from 'lucide-react'
import { api, type AddonStream, type Release, type StreamCheck } from '../api'
import { btn, btnGhost, Modal, Notice } from './ui'
import { CheckPanel } from './StreamCheckView'
import DownloadModal from './DownloadModal'
import type { EpisodeKey } from '../lib/addons'
import { ident, rememberPlay, sourceId } from '../lib/sourceMatch'

/** Para onde a fonte vai: dados do título/episódio que o player e o "assistir enquanto baixa" precisam. */
export type WatchContext = {
  videoType: string; videoId?: string; title: string; subtitle?: string; poster?: string; back: string
  kind: 'MOVIE' | 'SERIES' | 'ANIME'; catalogRef: string; season?: number | null; episode?: number | null; runtimeMin?: number | null
  /** nomes do título (o do catálogo e o original) e o ano, para conferir o nome das fontes */
  titles?: string[]; year?: number | null
  /** vídeo para o player buscar legendas em português (OpenSubtitles) quando a fonte não trouxer */
  captions?: EpisodeKey
}

const safeName = (s: string) => s.replace(/[\\/:*?"<>|]/g, '').trim()

/** Release sintético para o fluxo de torrent já existente (qBittorrent em ordem, apagado ao sair). */
const asRelease = (s: AddonStream, ctx: WatchContext): Release => ({
  guid: s.key, title: s.filename ?? s.description?.split('\n')[0] ?? ctx.title, resolution: s.resolution, source: s.source, codec: s.codec,
  sizeBytes: s.sizeBytes ?? 0, seeders: s.seeders, indexer: s.addonName, indexerId: 0, magnetUrl: s.magnet,
  audioHints: s.audioHints, subtitleHints: s.subtitleHints, season: ctx.season ?? undefined, episode: ctx.episode ?? undefined,
})

/**
 * Verificação antes de tocar: testa a fonte (velocidade, paradas, salto para o meio) e analisa o vídeo (resolução,
 * codec, HDR, taxa de bits). Fontes HTTP tocam no player do StreamHub; torrents seguem para o qBittorrent.
 */
export default function StreamCheckModal({ stream, ctx, onClose, onChecked, dubKeys, verifyKeys }: {
  stream: AddonStream; ctx: WatchContext; onClose: () => void
  /** fontes do mesmo vídeo com o nome conferido: o servidor compara o áudio desta com o delas (é mesmo o título?) */
  verifyKeys?: string[]
  /** "Dublado sincronizado": fontes dubladas de onde o servidor tira o áudio em português, na ordem de preferência */
  dubKeys?: string[]
  /** resultado do teste, para a lista de fontes mostrar o selo */
  onChecked?: (c: StreamCheck) => void
}) {
  const nav = useNavigate()
  const startedAt = useRef(Date.now())
  const [sid, setSid] = useState<string>()
  const [check, setCheck] = useState<StreamCheck>()
  const [err, setErr] = useState<string>()
  const [busy, setBusy] = useState(true)
  const [torrent, setTorrent] = useState(false)
  const [round, setRound] = useState(0)

  useEffect(() => {
    if (stream.kind === 'EXTERNAL') { setBusy(false); return }
    let dead = false
    setBusy(true); setErr(undefined)
    ;(async () => {
      try {
        if (stream.kind === 'TORRENT') {
          const c = await api<StreamCheck>(`/addons/streams/${stream.key}/check${ctx.runtimeMin ? '?runtime=' + ctx.runtimeMin : ''}`, { method: 'POST' })
          if (!dead) { setCheck(c); onChecked?.(c) }
          return
        }
        let id = sid
        if (!id) {
          id = (await api<{ id: string }>('/addons/play', { method: 'POST', json: {
            streamKey: stream.key, videoType: ctx.videoType, videoId: ctx.videoId, title: ctx.title, subtitle: ctx.subtitle, poster: ctx.poster, back: ctx.back,
            dubKeys, verifyKeys, expectedMin: ctx.kind === 'ANIME' ? null : ctx.runtimeMin ?? null, movie: ctx.kind === 'MOVIE',
          } })).id
          if (dead) return
          setSid(id)
          // o player marca a fonte (errada ou conferida) quando o servidor terminar de conferir
          rememberPlay(id, ctx.videoId, ident(sourceId(stream)))
        }
        const c = await api<StreamCheck>(`/addons/play/${id}/check${round > 0 ? '?force=true' : ''}`, { method: 'POST' })
        if (!dead) { setCheck(c); onChecked?.(c) }
      } catch (e) {
        if (!dead) setErr((e as Error).message)
      } finally {
        if (!dead) setBusy(false)
      }
    })()
    return () => { dead = true }
  }, [stream.key, round]) // eslint-disable-line react-hooks/exhaustive-deps

  if (torrent) {
    return <DownloadModal release={asRelease(stream, ctx)} watch title={ctx.title} kind={ctx.kind} catalogRef={ctx.catalogRef}
      relDefault={safeName(ctx.title)} poster={ctx.poster} fileIndex={stream.fileIdx} runtimeMin={ctx.runtimeMin} captions={ctx.captions} onClose={onClose} />
  }

  const play = () => {
    if (stream.kind === 'TORRENT') { setTorrent(true); return }
    // o player confere a resolução real contra a anunciada e busca legenda PT-BR se a fonte não trouxer
    if (sid) { onClose(); nav(`/play/${sid}`, { state: { advertised: stream.resolution, startedAt: startedAt.current, captions: ctx.captions } }) }
  }
  const bad = check?.verdict === 'INSTAVEL'
  const offline = check?.verdict === 'OFFLINE'

  return (
    <Modal title={ctx.subtitle ? `${ctx.title} · ${ctx.subtitle}` : ctx.title} onClose={onClose} wide>
      <p className="mb-4 line-clamp-3 whitespace-pre-line break-words text-xs text-zinc-400" title={stream.description}>
        <b className="text-zinc-300">{stream.addonName}</b> · {stream.description ?? stream.name}
      </p>
      {dubKeys?.length ? (
        <p className="mb-4 flex items-start gap-2 rounded-xl border border-sky-400/30 bg-sky-500/10 p-3 text-xs text-sky-100">
          <AudioLines size={16} className="mt-px shrink-0 text-sky-300" />
          <span><b>Dublado sincronizado:</b> a imagem vem desta fonte e o áudio em português de uma fonte dublada. O servidor compara os dois
            áudios e acerta o tempo antes de tocar (cerca de 20 a 40 s, uma vez por episódio).</span>
        </p>
      ) : null}
      {stream.kind === 'EXTERNAL' ? (
        <div className="space-y-3">
          <Notice text="Esta fonte abre em outro site ou aplicativo: o StreamHub não consegue testá-la nem tocá-la aqui." />
          <a href={stream.externalUrl} target="_blank" rel="noreferrer noopener" className={btn}><ExternalLink size={16} />Abrir fora do StreamHub</a>
        </div>
      ) : busy ? (
        <div className="flex items-center gap-3 rounded-xl border border-line bg-surface/50 p-4">
          <Loader2 size={22} className="shrink-0 animate-spin text-accent-400" />
          <div>
            <p className="font-semibold">{stream.kind === 'TORRENT' ? 'Avaliando o torrent…' : 'Testando a fonte…'}</p>
            <p className="text-xs text-zinc-400">{stream.kind === 'TORRENT' ? 'Lendo seeders e qualidade informados pelo addon.'
              : 'Medindo velocidade e estabilidade e analisando o vídeo (resolução, codec, taxa de bits). Leva alguns segundos.'}</p>
          </div>
        </div>
      ) : err ? <Notice text={err} /> : check && <CheckPanel check={check} />}

      {stream.kind !== 'EXTERNAL' && (
        <div className="mt-5 flex flex-wrap items-center gap-2">
          {/* não precisa esperar o teste: o servidor já começou a preparar o vídeo e o resultado aparece no player */}
          <button className={btn + (bad ? ' !bg-amber-600 hover:!bg-amber-500' : '')} disabled={offline || (stream.kind === 'HTTP' && !sid) || (stream.kind === 'TORRENT' && busy)} onClick={play}>
            <Play size={16} />{bad ? 'Assistir mesmo assim' : stream.kind === 'TORRENT' ? 'Assistir (enquanto baixa)' : dubKeys?.length ? 'Assistir dublado' : busy ? 'Assistir agora' : 'Assistir'}
          </button>
          {busy && stream.kind === 'HTTP' && sid && <span className="text-xs text-zinc-500">ou espere o teste terminar</span>}
          {stream.kind === 'HTTP' && <button className={btnGhost} disabled={busy} onClick={() => setRound((r) => r + 1)}><RefreshCw size={14} />Testar de novo</button>}
          <button className={btnGhost} onClick={onClose}>Escolher outra fonte</button>
        </div>
      )}
    </Modal>
  )
}
