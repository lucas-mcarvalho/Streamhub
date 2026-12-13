import { useEffect, useRef, useState } from 'react'
import { Download, Play } from 'lucide-react'
import { api, fmtBytes, type Download as DownloadT, type Location, type Release } from '../api'
import { Bar, btn, input, Modal, Notice, Spinner } from './ui'
import { useToast } from './Toast'
import { flyToDownloads } from './DownloadFly'
import { useEpisodePicker } from './EpisodePicker'
import TorrentWatch from './TorrentWatch'
import { useAsync } from '../hooks'
import type { EpisodeKey } from '../lib/addons'

/** Baixar o release, ou ({@code watch}) assistir enquanto baixa: o torrent baixa em ordem e o player abre logo. */
export default function DownloadModal({ release, title, kind, catalogRef, relDefault, poster, watch, fileIndex, runtimeMin, captions, onClose }: {
  release: Release; title: string; kind: string; catalogRef: string; relDefault: string; poster?: string; watch?: boolean
  /** vídeo do torrent já conhecido (addons informam qual arquivo é o episódio) */
  fileIndex?: number | null
  /** duração em minutos: com ela, a tela de espera diz se a velocidade basta para tocar sem parar */
  runtimeMin?: number | null
  /** vídeo para o player buscar legendas em português */
  captions?: EpisodeKey
  onClose: () => void
}) {
  const toast = useToast()
  const locs = useAsync(() => api<Location[]>('/storage/locations'), [])
  const [locId, setLocId] = useState<string>('')
  const [rel, setRel] = useState(relDefault)
  const [busy, setBusy] = useState(false)
  const isPack = kind !== 'MOVIE' && release.episode == null
  const [chooseFiles, setChooseFiles] = useState(isPack)
  const [streaming, setStreaming] = useState<DownloadT>()
  const [autoFailed, setAutoFailed] = useState(false)
  const fits = (l?: Location) => !!l && !l.offline && l.usage.free > release.sizeBytes
  const preferred = locs.data?.find((l) => l.kind === kind && l.isDefault) ?? locs.data?.find((l) => l.kind === 'GENERAL' && l.isDefault)
  // só assistir: o disco só guarda o vídeo enquanto ele toca, então vale qualquer um com espaço (o padrão primeiro)
  const roomiest = locs.data?.filter(fits).sort((a, b) => b.usage.free - a.usage.free)[0]
  const chosen = locs.data?.find((l) => String(l.id) === locId) ?? (watch && !fits(preferred) ? roomiest ?? preferred : preferred)
  const enough = chosen ? chosen.usage.free > release.sizeBytes : false

  const removeChosen = async () => {
    if (!chosen || !confirm(`Remover "${chosen.name}" da lista de locais de download?\n\nOs arquivos no disco NÃO são apagados.`)) return
    try { await api(`/storage/locations/${chosen.id}`, { method: 'DELETE' }); setLocId(''); locs.reload(); toast('Local removido da lista') }
    catch (e) { toast((e as Error).message, 'err') }
  }

  const pick = useEpisodePicker()
  const start = async (e?: React.MouseEvent<HTMLButtonElement>) => {
    const from = e?.currentTarget.getBoundingClientRect()
    setBusy(true)
    try {
      const created = await api<DownloadT>('/downloads', { method: 'POST', json: {
        title: release.title, kind, catalogRef, indexer: release.indexer, magnetUrl: release.magnetUrl, downloadUrl: release.downloadUrl,
        // assistir: o torrent espera a escolha do vídeo (que então baixa em ordem, do começo)
        sizeBytes: release.sizeBytes, locationId: chosen?.id, relativePath: rel, chooseFiles: watch || chooseFiles, watchOnly: !!watch,
      } })
      if (watch) { setStreaming(created); return }
      onClose()
      // escolher episódios: o seletor abre aqui mesmo, e a animação acontece ao confirmar a escolha
      if (chooseFiles) { pick(created); return }
      if (from) flyToDownloads(from, poster)
      toast('Download iniciado')
    } catch (e) { toast((e as Error).message, 'err'); if (watch) setAutoFailed(true) } finally { setBusy(false) }
  }
  // só assistir: sem perguntas, começa sozinho no disco escolhido acima (a escolha só aparece se nenhum disco servir)
  const autoStarted = useRef(false)
  const canAuto = watch && !locs.loading && !autoFailed && fits(chosen)
  useEffect(() => {
    if (!canAuto || autoStarted.current) return
    autoStarted.current = true
    start()
  }, [canAuto]) // eslint-disable-line react-hooks/exhaustive-deps

  if (streaming || canAuto) {
    if (!streaming) {
      return (
        <Modal title="Assistir" onClose={onClose}>
          <div className="flex items-center gap-3"><Spinner /><p className="text-sm">Preparando o torrent…</p></div>
        </Modal>
      )
    }
    return (
      <Modal title="Assistir" onClose={onClose}>
        <TorrentWatch download={streaming} season={release.season} episode={release.episode} fileIndex={fileIndex ?? release.fileIdx} runtimeMin={runtimeMin}
          animeId={catalogRef.startsWith('anilist:anime:') && release.indexerId === 0 ? catalogRef.split(':')[2] : undefined}
          advertised={release.resolution} captions={captions} onClose={onClose} />
      </Modal>
    )
  }
  return (
    <Modal title={watch ? 'Assistir enquanto baixa' : 'Iniciar download'} onClose={onClose}>
      <dl className="mb-4 space-y-1 text-sm">
        <div><dt className="inline text-zinc-400">Conteúdo: </dt><dd className="inline break-all">{title}</dd></div>
        <div><dt className="inline text-zinc-400">Release: </dt><dd className="inline break-all">{release.title}</dd></div>
        <div><dt className="inline text-zinc-400">Qualidade: </dt><dd className="inline">{release.resolution} {release.source ?? ''} {release.codec ?? ''}</dd></div>
        <div><dt className="inline text-zinc-400">Tamanho estimado: </dt><dd className="inline">{fmtBytes(release.sizeBytes)}</dd></div>
      </dl>
      {locs.loading ? <Spinner /> : locs.data?.length === 0 ? <Notice text="Nenhuma pasta registrada. Vá em Armazenamento e registre uma." /> : (
        <>
          <label className="text-xs text-zinc-400">{watch ? 'Disco usado enquanto assiste' : 'Disco / pasta de destino'}</label>
          <select className={input + ' mb-2'} value={chosen ? String(chosen.id) : ''} onChange={(e) => setLocId(e.target.value)}>
            {locs.data?.map((l) => <option key={l.id} value={l.id} disabled={l.offline}>{l.name} — {l.path} {l.offline ? '(disco desconectado)' : `(${fmtBytes(l.usage.free)} livres)`}</option>)}
          </select>
          {chosen && <button type="button" onClick={removeChosen} className="mb-2 text-xs text-red-400 hover:underline">🗑 Remover esta opção de disco da lista</button>}
          {chosen?.offline && <p className="mb-2 text-xs text-red-400">Este disco está desconectado. Conecte-o ou escolha outra pasta.</p>}
          {chosen && <div className="mb-3"><Bar percent={chosen.percentUsed} warn={!enough} />
            <p className={`mt-1 text-xs ${enough ? 'text-zinc-400' : 'text-red-400'}`}>Espaço livre: {fmtBytes(chosen.usage.free)} {enough ? '' : '— insuficiente para este download'}</p></div>}
          {!watch && <>
            <label className="text-xs text-zinc-400">Subpasta (opcional)</label>
            <input className={input + ' mb-4'} value={rel} onChange={(e) => setRel(e.target.value)} />
          </>}
          {watch ? (
            <p className="mb-4 rounded-lg border border-line bg-surface2/40 p-3 text-xs text-zinc-400">
              Nada fica salvo: o vídeo usa este disco só enquanto você assiste e é apagado alguns minutos depois que você sair do player.
              Ele baixa em ordem, do começo, e o player abre assim que o começo chegar. Se o torrent tiver vários episódios, você escolhe qual assistir.
              Pular para um trecho que ainda não baixou espera o download chegar lá.
            </p>
          ) : (
          <label className="mb-4 flex cursor-pointer items-start gap-2 rounded-lg border border-line bg-surface2/40 p-3 text-sm">
            <input type="checkbox" className="mt-0.5 accent-accent-500" checked={chooseFiles} onChange={(e) => setChooseFiles(e.target.checked)} />
            <span><b>Escolher quais episódios baixar</b><br /><span className="text-xs text-zinc-400">
              {isPack ? 'Este release parece um pacote com vários episódios. ' : ''}A lista de episódios abre aqui mesmo assim que o torrent informar os arquivos. Dá para mudar a escolha depois, com o download em andamento.</span></span>
          </label>
          )}
          <button className={btn + ' w-full py-2.5'} disabled={busy || !chosen || chosen.offline || !enough} onClick={start}>
            {watch ? <><Play size={16} />{busy ? 'Iniciando…' : 'Assistir agora'}</> : <><Download size={16} />{busy ? 'Iniciando…' : 'Iniciar download'}</>}</button>
        </>
      )}
    </Modal>
  )
}
