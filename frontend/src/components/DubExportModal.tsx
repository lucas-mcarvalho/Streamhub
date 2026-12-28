import { useMemo, useState } from 'react'
import { createPortal } from 'react-dom'
import { useNavigate } from 'react-router-dom'
import { Download } from 'lucide-react'
import { api, fmtBytes, type AddonStream, type LibraryFile, type Location } from '../api'
import { useAsync } from '../hooks'
import { libraryMatches, type DubExport } from '../lib/dubbed'
import type { WatchContext } from './StreamCheckModal'
import { useToast } from './Toast'
import { btn, btnGhost, input, Modal, Notice, Spinner } from './ui'

/**
 * Prepara um MKV com o áudio em português já sincronizado. A imagem vem da fonte escolhida ({@code stream}, que o servidor
 * baixa) ou de um episódio que já está na biblioteca.
 */
export default function DubExportModal({ stream, file, dubKeys, dubbed, ctx, onClose }: {
  stream?: AddonStream; file?: LibraryFile; dubKeys: string[]
  /** a própria fonte já é dublada: só baixa e deixa o português como principal */
  dubbed?: boolean
  ctx: WatchContext; onClose: () => void
}) {
  const toast = useToast()
  const nav = useNavigate()
  const locs = useAsync(() => api<Location[]>('/storage/locations'), [])
  const library = useAsync(() => api<LibraryFile[]>('/library'), [])
  const have = useMemo(() => libraryMatches(library.data ?? [], ctx.titles?.length ? ctx.titles : [ctx.title], ctx.season, ctx.episode), [library.data, ctx])
  const [from, setFrom] = useState(file?.id ?? '')   // '' = baixar a fonte
  const [locId, setLocId] = useState('')
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string>()
  const files = file && !have.some((f) => f.id === file.id) ? [file, ...have] : have
  const chosen = locs.data?.find((l) => String(l.id) === locId) ?? locs.data?.find((l) => l.kind === ctx.kind && l.isDefault)
    ?? locs.data?.find((l) => l.kind === 'GENERAL' && l.isDefault)
  const label = `${ctx.title}${ctx.season != null ? ` · T${ctx.season}` : ''}${ctx.episode != null ? ` · Episódio ${ctx.episode}` : ''}`

  const start = async () => {
    setBusy(true); setErr(undefined)
    try {
      await api<DubExport>('/addons/dubbed', { method: 'POST', json: {
        streamKey: from ? null : stream?.key, libraryId: from || null, dubKeys, dubbed: !!dubbed, kind: ctx.kind, title: ctx.title,
        season: ctx.season, episode: ctx.episode, locationId: from ? null : chosen?.id,
      } })
      toast('Preparando o episódio dublado: acompanhe em Downloads')
      onClose()
      nav('/downloads')
    } catch (e) { setErr((e as Error).message) } finally { setBusy(false) }
  }

  return createPortal(
    <Modal title={dubbed ? 'Baixar dublado' : 'Baixar com dublagem sincronizada'} onClose={onClose}>
      <p className="mb-1 font-semibold">{label}</p>
      <p className="mb-4 text-sm text-zinc-300">
        {dubbed ? 'O episódio é baixado com o áudio em português como principal. Se a fonte só tiver a legenda em português, a dublagem vem de outra fonte, sincronizada.'
          : 'O servidor junta a melhor imagem com o áudio em português de uma fonte dublada, já no tempo certo, em um MKV só. O português é o áudio principal e o original fica como segunda opção.'}
        {' '}O arquivo vai para a biblioteca, pronto para abrir na TV.
      </p>
      {locs.loading || library.loading ? <Spinner /> : (
        <>
          {files.length > 0 && !dubbed && (
            <label className="mb-3 block text-xs text-zinc-400">Imagem
              <select className={input + ' mt-1'} value={from} onChange={(e) => setFrom(e.target.value)}>
                {stream && <option value="">Baixar esta fonte ({[stream.resolution, stream.sizeBytes ? fmtBytes(stream.sizeBytes) : ''].filter((x) => x && x !== '?').join(' · ') || stream.addonName})</option>}
                {files.map((f) => <option key={f.id} value={f.id}>Já tenho: {f.name} ({fmtBytes(f.sizeBytes)})</option>)}
              </select>
            </label>
          )}
          {from ? <p className="mb-4 text-xs text-zinc-400">O arquivo novo fica na mesma pasta, com “[Dublado]” no nome. O que você já tem não é alterado nem apagado.</p>
            : locs.data?.length === 0 ? <Notice text="Nenhuma pasta registrada. Vá em Armazenamento e registre uma." /> : (
              <label className="mb-4 block text-xs text-zinc-400">Disco / pasta de destino
                <select className={input + ' mt-1'} value={chosen ? String(chosen.id) : ''} onChange={(e) => setLocId(e.target.value)}>
                  {!chosen && <option value="">Escolha…</option>}
                  {locs.data?.map((l) => <option key={l.id} value={l.id} disabled={l.offline}>{l.name} — {l.path} {l.offline ? '(disco desconectado)' : `(${fmtBytes(l.usage.free)} livres)`}</option>)}
                </select>
              </label>
            )}
        </>
      )}
      {(err || locs.error) && <div className="mb-3"><Notice text={err ?? locs.error!} /></div>}
      <div className="flex justify-end gap-2">
        <button className={btnGhost} onClick={onClose}>Cancelar</button>
        <button className={btn} disabled={busy || locs.loading || library.loading || (!from && (!stream || !chosen || chosen.offline))} onClick={start}><Download size={16} />{busy ? 'Enviando…' : from ? 'Adicionar dublagem' : 'Baixar dublado'}</button>
      </div>
    </Modal>,
    document.body)
}
