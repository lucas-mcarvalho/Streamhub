import { useEffect, useState } from 'react'
import { CheckCircle2, ExternalLink, Eye, EyeOff, Loader2, Trash2, Zap } from 'lucide-react'
import { account, planName, setTorboxKey, TORBOX_KEY, type Account } from '../lib/torbox'
import { useStored } from '../lib/store'
import { openExternal, toast } from '../lib/native'
import { btn, btnGhost, input } from './ui'

const date = (iso?: string) => (iso ? new Date(iso).toLocaleDateString('pt-BR') : '')

/**
 * Chave do TorBox (Mais → TorBox). Fica só neste aparelho: não vai para o GitHub nem para os addons. Com ela, os
 * torrents que já estão prontos no TorBox tocam na hora por link direto.
 */
export function TorboxSection() {
  const [saved] = useStored<string>(TORBOX_KEY, '')
  const [draft, setDraft] = useState('')
  const [show, setShow] = useState(false)
  const [busy, setBusy] = useState(false)
  const [acc, setAcc] = useState<Account>()
  const [error, setError] = useState<string>()

  // com a chave salva, mostra o plano e a validade
  useEffect(() => {
    setAcc(undefined); setError(undefined)
    if (!saved) return
    let alive = true
    account().then((a) => { if (alive) setAcc(a) }).catch((e) => { if (alive) setError((e as Error).message) })
    return () => { alive = false }
  }, [saved])

  const connect = async () => {
    const k = draft.trim()
    if (!k) return
    setBusy(true); setError(undefined)
    try {
      const a = await account(k)
      setTorboxKey(k)
      setAcc(a); setDraft('')
      toast('TorBox conectado')
    } catch (e) { setError((e as Error).message) } finally { setBusy(false) }
  }

  if (saved) {
    const expired = acc?.expires ? new Date(acc.expires).getTime() < Date.now() : false
    return (
      <div className="space-y-3 px-4 py-3">
        <p className="flex items-center gap-2 text-sm font-semibold">
          {acc ? <CheckCircle2 size={16} className={expired ? 'text-amber-500' : 'text-emerald-500'} /> : error ? <Zap size={16} className="text-red-500" /> : <Loader2 size={16} className="animate-spin text-muted" />}
          {acc ? `Conectado · ${planName(acc.plan)}` : error ? 'Não deu para conferir a chave' : 'Conferindo a chave…'}
        </p>
        {acc?.expires && <p className={`text-xs ${expired ? 'text-amber-500' : 'text-muted'}`}>{expired ? 'Assinatura vencida em ' : 'Assinatura válida até '}{date(acc.expires)}</p>}
        {error && <p className="text-xs text-red-500">{error}</p>}
        <p className="text-xs text-muted">Os torrents que já estão prontos no TorBox aparecem com <b className="text-fg">⚡ TorBox</b> e tocam na hora, sem baixar pelo celular. Os outros continuam pelo torrent no aparelho.</p>
        <button className={btnGhost + ' w-full text-red-500'} onClick={() => { if (confirm('Remover a chave do TorBox deste aparelho?')) { setTorboxKey(''); toast('Chave removida') } }}>
          <Trash2 size={15} />Remover a chave
        </button>
      </div>
    )
  }

  return (
    <div className="space-y-3 px-4 py-3">
      <p className="text-xs text-muted">Com uma assinatura do TorBox, os torrents que já estão prontos lá tocam na hora, por link direto, sem baixar pelo celular. Cole a chave da API (fica só neste aparelho).</p>
      <div className="relative">
        <input className={input + ' pr-11 font-mono'} type={show ? 'text' : 'password'} value={draft} onChange={(e) => setDraft(e.target.value)}
          placeholder="Chave da API do TorBox" aria-label="Chave da API do TorBox" autoComplete="off" spellCheck={false}
          onKeyDown={(e) => { if (e.key === 'Enter') connect() }} />
        <button className="absolute inset-y-0 right-0 grid w-11 place-items-center text-muted" onClick={() => setShow(!show)} aria-label={show ? 'Esconder a chave' : 'Mostrar a chave'}>
          {show ? <EyeOff size={16} /> : <Eye size={16} />}
        </button>
      </div>
      {error && <p className="text-xs text-red-500">{error}</p>}
      <div className="flex gap-2">
        <button className={btn + ' flex-1'} disabled={busy || !draft.trim()} onClick={connect}>{busy ? <Loader2 size={16} className="animate-spin" /> : <Zap size={16} />}Conectar</button>
        <button className={btnGhost} onClick={() => openExternal('https://torbox.app/settings')}><ExternalLink size={15} />Pegar a chave</button>
      </div>
    </div>
  )
}
