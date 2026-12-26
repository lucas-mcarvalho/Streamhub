import { useEffect, useState } from 'react'
import { Loader2, RotateCcw, Save, ShieldCheck } from 'lucide-react'
import { askPermission, backupStatus, exportBackup, restoreBackup, takeRestored, type BackupStatus } from '../lib/backup'
import { toast } from '../lib/native'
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

/** Mais → Backup. */
export function BackupSection() {
  const [status, setStatus] = useState<BackupStatus>()
  const [message, setMessage] = useState<string>()
  const { busy, error, restore } = useRestore()
  useEffect(() => { backupStatus().then(setStatus).catch(() => {}) }, [])
  const save = async () => {
    setMessage(undefined)
    try { if (await exportBackup()) toast('Cópia salva') } catch (e) { setMessage((e as Error).message) }
  }
  const failure = error ?? message
  return (
    <div className="space-y-3 px-4 py-3">
      <div>
        <p className="text-sm font-semibold">Lista, histórico e ajustes</p>
        <p className="text-xs text-muted">Ao sair do app, uma cópia é salva em Documentos/StreamHub. Ela continua no celular se você apagar o app: ao instalar de novo, toque em Recuperar. A chave do TorBox e os addons com link pessoal não entram na cópia.</p>
      </div>
      {status?.needsPermission
        ? <button className={btn + ' w-full'} onClick={() => askPermission(true).then((s) => s && setStatus(s))}><ShieldCheck size={15} />Permitir a cópia automática</button>
        : status && <p className="text-xs">{status.savedAt > 0 ? `Última cópia: ${new Date(status.savedAt).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'short' })}` : 'Ainda não há cópia: ela é criada quando houver algo na lista ou no histórico.'}</p>}
      {status?.error && <p className="text-xs text-red-500">A última cópia automática falhou: {status.error}</p>}
      {failure && <p className="text-xs text-red-500">{failure}</p>}
      <div className="flex gap-2">
        <button className={btnGhost + ' flex-1'} onClick={save}><Save size={15} />Salvar uma cópia</button>
        <button className={btnGhost + ' flex-1'} disabled={busy} onClick={restore}><RotateCcw size={15} />Recuperar</button>
      </div>
    </div>
  )
}

/** Depois de recuperar, o app recarrega e mostra o que voltou. */
export function RestoredNotice() {
  const [r, setR] = useState(takeRestored)
  if (!r) return null
  return (
    <Sheet title="Dados recuperados" onClose={() => setR(null)}>
      <p className="text-sm text-muted">{r.titles === 1 ? '1 título voltou' : `${r.titles} títulos voltaram`}, junto com o progresso e os seus ajustes. Se você usa o TorBox, ponha a chave de novo em Mais → TorBox.</p>
      {r.addAgain.length > 0 && <p className="mt-3 text-sm text-muted">Estes addons têm link pessoal e precisam ser adicionados de novo em Addons: <b className="text-fg">{r.addAgain.join(', ')}</b>.</p>}
      <button className={btn + ' mt-5 w-full py-3'} onClick={() => setR(null)}>Continuar</button>
    </Sheet>
  )
}
