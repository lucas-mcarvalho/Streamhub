import { useState } from 'react'
import { CheckCircle2, Download, ExternalLink, Loader2, RefreshCw, Sparkles, X } from 'lucide-react'
import { checkUpdate, currentVersion, dismiss, dismissed, installUpdate, useUpdate, type Release, type UpdateState } from '../lib/update'
import { isDesktop, openExternal } from '../lib/native'
import { useOpened } from './motion'
import { btn, btnGhost, card } from './ui'

const mb = (b: number) => (b / 1024 / 1024).toFixed(1).replace('.', ',') + ' MB'

/** Notas da release, sem o título (e curtas: o resto fica na página da release). */
function Notes({ r }: { r: Release }) {
  const lines = r.notes.split('\n').map((l) => l.trim()).filter((l) => l && !/^streamhub\b/i.test(l)).slice(0, 8)
  if (!lines.length) return null
  return (
    <div className="mt-2 max-h-40 overflow-y-auto rounded-xl bg-surface2/60 p-3 text-xs leading-relaxed text-fg/85">
      {lines.map((l, i) => <p key={i} className={l.startsWith('-') ? 'pl-2' : 'mt-1 font-semibold first:mt-0'}>{l.startsWith('-') ? '• ' + l.slice(1).trim() : l}</p>)}
    </div>
  )
}

function Action({ s }: { s: UpdateState }) {
  if (s.step === 'downloading') {
    const pct = s.total ? Math.min(100, Math.round((s.done / s.total) * 100)) : 0
    return (
      <div className="mt-3">
        <div className="h-2 overflow-hidden rounded-full bg-fg/10"><div className="h-full rounded-full bg-accent-500 transition-all" style={{ width: `${Math.max(3, pct)}%` }} /></div>
        <p className="mt-1 text-[11px] text-muted">Baixando… {mb(s.done)}{s.total ? ` de ${mb(s.total)}` : ''}</p>
      </div>
    )
  }
  if (s.step === 'available' || s.step === 'ready' || s.step === 'permission' || (s.step === 'error' && s.release)) {
    const r = s.release!
    return (
      <>
        {s.step === 'permission' && <p className="mt-2 text-xs text-amber-500">Permita “instalar apps desconhecidos” para o app Filmes e Séries na tela que abriu, volte e toque em Instalar.</p>}
        {s.step === 'error' && <p className="mt-2 text-xs text-red-500">{s.error}</p>}
        <button className={btn + ' mt-3 w-full'} onClick={() => installUpdate(r)}>
          <Download size={16} />{s.step === 'ready' || s.step === 'permission' ? (isDesktop ? 'Instalar e reabrir' : 'Instalar') : s.step === 'error' ? 'Tentar de novo' : (isDesktop ? `Baixar e atualizar (${mb(r.size)})` : `Baixar e instalar (${mb(r.size)})`)}
        </button>
      </>
    )
  }
  return null
}

/** Seção de Mais: versão instalada, procurar agora e instalar. */
export function UpdateSection() {
  const s = useUpdate()
  const release = 'release' in s ? s.release : undefined
  return (
    <div className="px-4 py-3">
      <div className="flex items-center gap-3">
        <div className="min-w-0 flex-1">
          <p className="text-sm font-semibold">Versão instalada: {currentVersion()}</p>
          <p className="text-xs text-muted">
            {s.step === 'checking' ? 'Procurando…'
              : s.step === 'none' ? 'Você já tem a versão mais nova.'
              : release ? `Nova versão: ${release.version}`
              : s.step === 'error' ? s.error : 'O app procura sozinho a cada 12 horas.'}
          </p>
        </div>
        <button className={btnGhost + ' px-3'} disabled={s.step === 'checking' || s.step === 'downloading'} onClick={() => checkUpdate(true)} aria-label="Procurar atualização">
          {s.step === 'checking' ? <Loader2 size={16} className="animate-spin" /> : s.step === 'none' ? <CheckCircle2 size={16} /> : <RefreshCw size={16} />}Procurar
        </button>
      </div>
      {release && <Notes r={release} />}
      <Action s={s} />
      {release && <button className="mt-2 flex items-center gap-1 text-xs text-accent-400" onClick={() => openExternal(release.page)}><ExternalLink size={12} />Ver a release no GitHub</button>}
    </div>
  )
}

/** Aviso na tela inicial quando a busca automática acha uma versão nova. */
export function UpdateBanner() {
  const s = useUpdate()
  const open = useOpened()
  const [closed, setClosed] = useState(false)
  const release = 'release' in s ? s.release : undefined
  if (!open || !release || closed || (s.step === 'available' && dismissed(release.version))) return null
  return (
    <div className={card + ' mx-4 mt-3 p-4'}>
      <div className="flex items-start gap-3">
        <span className="grid h-10 w-10 shrink-0 place-items-center rounded-xl bg-accent-500 text-onaccent"><Sparkles size={20} /></span>
        <div className="min-w-0 flex-1">
          <p className="font-bold">Atualização disponível: {release.version}</p>
          <p className="text-xs text-muted">Você está na {currentVersion()}. Instala por cima, sem perder a lista e o progresso.</p>
        </div>
        {s.step === 'available' && <button className="press -m-1 p-1 text-muted" aria-label="Agora não" onClick={() => { dismiss(release.version); setClosed(true) }}><X size={18} /></button>}
      </div>
      <Action s={s} />
    </div>
  )
}
