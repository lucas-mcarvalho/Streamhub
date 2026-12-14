import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowDown, ArrowUp, ClipboardPaste, HelpCircle, Loader2, Plus, Puzzle, Trash2 } from 'lucide-react'
import { abilities, hasSuggestion, installed, installSuggestion, normalize, saveAddons, SUGGESTED, verify, type Addon, type Suggestion } from '../lib/addons'
import { useStored } from '../lib/store'
import { toast } from '../lib/native'
import { PageHeader } from '../components/cards'
import { btn, btnGhost, card, Img, input, Pill } from '../components/ui'

const KIND_TONE = { fontes: 'good', torrent: 'warn', 'catálogo': 'plain', legendas: 'accent' } as const

function Switch({ on, onChange, label }: { on: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <button role="switch" aria-checked={on} aria-label={label} onClick={() => onChange(!on)}
      className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${on ? 'bg-accent-500' : 'bg-surface2 ring-1 ring-line'}`}>
      <span className={`absolute top-1 h-5 w-5 rounded-full bg-white shadow transition-all ${on ? 'left-6' : 'left-1'}`} />
    </button>
  )
}

/** Instalar, ligar/desligar, ordenar e remover addons. A ordem define quem aparece primeiro nas fontes empatadas. */
export default function Addons() {
  const [list] = useStored<Addon[]>('anime.addons.v1', installed())
  const [url, setUrl] = useState('')
  const [busy, setBusy] = useState<string>()
  const [error, setError] = useState<string>()
  const [sugError, setSugError] = useState<string>()

  const add = async (raw: string) => {
    setError(undefined)
    let u: string
    try { u = normalize(raw) } catch (e) { setError((e as Error).message); return }
    if (list.some((a) => a.url === u)) { setError('Este addon já está instalado'); return }
    setBusy(u)
    try {
      const a = await verify(u)
      saveAddons([...installed(), a])
      setUrl('')
      toast(`${a.manifest.name} instalado`)
    } catch (e) { setError((e as Error).message) } finally { setBusy(undefined) }
  }
  /** Sugestão: algumas pedem um token gerado no site do addon (o app gera sozinho). */
  const addSuggestion = async (s: Suggestion) => {
    setSugError(undefined)
    setBusy(s.url)
    try {
      const a = await installSuggestion(s)
      if (!hasSuggestion(installed(), s)) saveAddons([...installed(), a])
      toast(`${a.manifest.name} instalado`)
    } catch (e) { setSugError(`${s.name}: ${(e as Error).message}`) } finally { setBusy(undefined) }
  }
  const update = (fn: (l: Addon[]) => Addon[]) => saveAddons(fn(installed()))
  const move = (i: number, d: number) => update((l) => { const c = [...l]; const [x] = c.splice(i, 1); c.splice(i + d, 0, x); return c })
  const paste = async () => { try { setUrl(await navigator.clipboard.readText()) } catch { setError('Não deu para ler a área de transferência: cole com toque longo') } }
  const missing = SUGGESTED.filter((s) => !hasSuggestion(list, s))

  return (
    <div className="animate-fade">
      <PageHeader title="Addons" sub="De onde vêm os episódios, catálogos e legendas"
        right={<Link to="/guia#addons" className="press rounded-full bg-surface2 p-2 text-muted" aria-label="Ajuda"><HelpCircle size={20} /></Link>} />
      <div className="space-y-6 px-4 pt-4">
        <section className={card + ' p-4'}>
          <p className="text-sm font-semibold">Adicionar pelo link</p>
          <p className="mt-0.5 text-xs text-muted">Cole o link do manifest (https://…/manifest.json ou stremio://…).</p>
          <div className="mt-3 flex gap-2">
            <input value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://…/manifest.json" className={input} inputMode="url" autoCapitalize="off" autoCorrect="off" />
            <button className={btnGhost + ' px-3'} aria-label="Colar" onClick={paste}><ClipboardPaste size={18} /></button>
          </div>
          <button className={btn + ' mt-2 w-full'} disabled={!url.trim() || !!busy} onClick={() => add(url)}>
            {busy && !missing.some((s) => s.url === busy) ? <Loader2 size={16} className="animate-spin" /> : <Plus size={16} />}Instalar
          </button>
          {error && <p className="mt-2 text-xs text-red-500">{error}</p>}
        </section>

        <section>
          <h2 className="mb-2 text-sm font-bold text-muted">Instalados ({list.length})</h2>
          {list.length === 0 && <p className={card + ' p-4 text-sm text-muted'}>Nenhum addon. Instale as sugestões abaixo para começar a assistir.</p>}
          <ul className="space-y-2">
            {list.map((a, i) => (
              <li key={a.url} className={`${card} p-3 ${a.enabled ? '' : 'opacity-60'}`}>
                <div className="flex items-center gap-3">
                  {a.manifest.logo ? <Img src={a.manifest.logo} className="h-10 w-10 shrink-0 rounded-xl object-contain" /> : <span className="grid h-10 w-10 shrink-0 place-items-center rounded-xl bg-accent-500/15 text-accent-400"><Puzzle size={20} /></span>}
                  <div className="min-w-0 flex-1">
                    <p className="truncate font-semibold">{a.manifest.name} <span className="text-xs font-normal text-muted">{a.manifest.version}</span></p>
                    <div className="mt-1 flex flex-wrap gap-1">{abilities(a).map((x) => <Pill key={x}>{x}</Pill>)}</div>
                  </div>
                  <Switch on={a.enabled} label={`Ligar ${a.manifest.name}`} onChange={(v) => update((l) => l.map((x) => (x.url === a.url ? { ...x, enabled: v } : x)))} />
                </div>
                {a.manifest.description && <p className="mt-2 line-clamp-2 text-xs text-muted">{a.manifest.description}</p>}
                <div className="mt-2 flex items-center justify-end gap-1 text-muted">
                  <button className="press rounded-lg p-2 disabled:opacity-30" disabled={i === 0} aria-label="Subir" onClick={() => move(i, -1)}><ArrowUp size={16} /></button>
                  <button className="press rounded-lg p-2 disabled:opacity-30" disabled={i === list.length - 1} aria-label="Descer" onClick={() => move(i, 1)}><ArrowDown size={16} /></button>
                  <button className="press rounded-lg p-2 text-red-500" aria-label="Remover"
                    onClick={() => { if (confirm(`Remover ${a.manifest.name}?`)) update((l) => l.filter((x) => x.url !== a.url)) }}><Trash2 size={16} /></button>
                </div>
              </li>
            ))}
          </ul>
        </section>

        {missing.length > 0 && (
          <section>
            <h2 className="mb-2 text-sm font-bold text-muted">Sugestões para anime em PT-BR</h2>
            {sugError && <p className="mb-2 text-xs text-red-500">{sugError}</p>}
            <ul className="space-y-2">
              {missing.map((s) => (
                <li key={s.url} className={card + ' flex items-center gap-3 p-3'}>
                  <div className="min-w-0 flex-1">
                    <p className="flex items-center gap-2 font-semibold">{s.name}<Pill tone={KIND_TONE[s.kind]}>{s.kind}</Pill></p>
                    <p className="mt-0.5 text-xs text-muted">{s.why}</p>
                  </div>
                  <button className={btnGhost + ' px-3'} disabled={!!busy} onClick={() => addSuggestion(s)} aria-label={`Instalar ${s.name}`}>
                    {busy === s.url ? <Loader2 size={16} className="animate-spin" /> : <Plus size={16} />}
                  </button>
                </li>
              ))}
            </ul>
          </section>
        )}
        <p className="pb-4 text-[11px] text-muted">Os addons são serviços de terceiros: o app só mostra o que eles oferecem. Se um sair do ar, os outros continuam funcionando.</p>
      </div>
    </div>
  )
}
