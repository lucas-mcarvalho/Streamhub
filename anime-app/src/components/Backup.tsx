import { useEffect, useState } from 'react'
import { Loader2, RotateCcw, Trash2 } from 'lucide-react'
import { restoreBackup, takeRestored, wipeData } from '../lib/backup'
import { Sheet, btn, btnGhost } from './ui'

/** Ação "recuperar": escolhe o arquivo e junta os dados. Devolve também o andamento e o erro. */
function useRestore() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  const restore = async () => {
    setBusy(true); setError(undefined)
    try { await restoreBackup() } catch (e) { setError((e as Error).message) } finally { setBusy(false) }
  }
  return { busy, error, restore }
}

/** Boas-vindas: para quem apagou o app e instalou de novo. */
export function RestoreLink() {
  const { busy, error, restore } = useRestore()
  return (
    <div className="mb-4 text-center">
      <button className={btnGhost + ' w-full py-3'} disabled={busy} onClick={restore}>
        {busy ? <Loader2 size={16} className="animate-spin" /> : <RotateCcw size={16} />}Já usava o app? Recuperar meus dados
      </button>
      <p className={`mt-2 text-xs ${error ? 'text-red-500' : 'text-muted'}`}>{error ?? 'Escolha o arquivo mais recente na pasta Documentos/StreamHub.'}</p>
    </div>
  )
}

/** Mais → Conteúdo: apaga tudo, inclusive a cópia em Documentos/StreamHub, depois de confirmar. */
export function WipeButton() {
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  const wipe = async () => {
    setBusy(true); setError(undefined)
    try { await wipeData() } catch (e) { setError((e as Error).message); setBusy(false) }
  }
  return (
    <>
      <button className="flex w-full items-center gap-3 px-4 py-3 text-left text-red-500" onClick={() => { setError(undefined); setOpen(true) }}>
        <Trash2 size={16} /><span className="text-sm font-semibold">Apagar todos os dados</span>
      </button>
      {open && (
        <Sheet title="Apagar todos os dados?" onClose={() => { if (!busy) setOpen(false) }}>
          <p className="text-sm text-muted">A lista, o histórico, o progresso, os ajustes, os addons, a chave do TorBox e a cópia em Documentos/StreamHub serão apagados. Não dá para desfazer. O app vai fechar.</p>
          {error && <p className="mt-3 text-sm text-red-500">{error}</p>}
          <div className="mt-5 flex gap-2">
            <button className={btnGhost + ' flex-1 py-3'} disabled={busy} onClick={() => setOpen(false)}>Cancelar</button>
            <button className={btnGhost + ' flex-1 py-3 text-red-500'} disabled={busy} onClick={wipe}>
              {busy ? <Loader2 size={16} className="animate-spin" /> : <Trash2 size={16} />}Apagar tudo
            </button>
          </div>
        </Sheet>
      )}
    </>
  )
}

/** Depois de recuperar, o app recarrega e mostra o que voltou. {@code onDone}: já foi fechado, ou não havia nada. */
export function RestoredNotice({ onDone }: { onDone?: () => void }) {
  const [r, setR] = useState(takeRestored)
  useEffect(() => { if (!r) onDone?.() }, [r]) // eslint-disable-line react-hooks/exhaustive-deps
  if (!r) return null
  return (
    <Sheet title="Dados recuperados" onClose={() => setR(null)}>
      <p className="text-sm text-muted">{r.titles === 1 ? '1 título voltou' : `${r.titles} títulos voltaram`}, junto com o progresso e os seus ajustes. Se você usa o TorBox, ponha a chave de novo em Mais → TorBox.</p>
      {r.addAgain.length > 0 && <p className="mt-3 text-sm text-muted">Estes addons têm link pessoal e precisam ser adicionados de novo em Addons: <b className="text-fg">{r.addAgain.join(', ')}</b>.</p>}
      <button className={btn + ' mt-5 w-full py-3'} onClick={() => setR(null)}>Continuar</button>
    </Sheet>
  )
}
