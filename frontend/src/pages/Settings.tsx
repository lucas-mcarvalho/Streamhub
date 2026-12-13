import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, type Indexer, type IndexerSuggestion, type Integration } from '../api'
import { btn, btnGhost, input, Modal, Notice, PageTitle, Spinner } from '../components/ui'
import { tvBridge } from '../lib/tv'
import { useToast } from '../components/Toast'
import { useAsync } from '../hooks'

/** Addons que versões antigas guardavam só neste navegador ("Assistir online"); agora ficam no servidor. */
const LEGACY_KEY = 'streamhub.addons.v1'
function legacyAddons(): string[] {
  try {
    const list = JSON.parse(localStorage.getItem(LEGACY_KEY) || '[]') as { url?: unknown }[]
    return list.map((a) => a.url).filter((u): u is string => typeof u === 'string')
  } catch { return [] }
}

function AddonsCard() {
  const toast = useToast()
  const [legacy, setLegacy] = useState(legacyAddons)
  const [busy, setBusy] = useState(false)
  const importAll = async () => {
    setBusy(true)
    let ok = 0
    for (const url of legacy) {
      try { await api('/addons', { method: 'POST', json: { url } }); ok++ } catch { /* já instalado ou fora do ar */ }
    }
    localStorage.removeItem(LEGACY_KEY)
    localStorage.removeItem(LEGACY_KEY + '.nyaa')
    setLegacy([]); setBusy(false)
    toast(ok ? `${ok} addon(s) levados para o servidor` : 'Os addons deste navegador já estavam no servidor')
  }
  return (
    <section className="glass mb-8 flex flex-wrap items-center gap-3 rounded-2xl p-5">
      <div className="min-w-0 flex-1">
        <h2 className="text-lg font-semibold">Addons</h2>
        <p className="text-sm text-zinc-400">Fontes para assistir na hora (anime, filmes e séries), catálogos e legendas. Ficam no servidor e valem para todos os aparelhos.</p>
      </div>
      {legacy.length > 0 && <button className={btnGhost} disabled={busy} onClick={importAll}
        title="Addons salvos só neste navegador por versões antigas">{busy ? 'Importando…' : `Importar ${legacy.length} deste navegador`}</button>}
      <Link to="/addons" className={btn}>Gerenciar addons</Link>
    </section>
  )
}

type Schema = { definitionName: string; name: string; privacy: string; protocol: string; fields: { name: string; label: string; type: string; privacy: string }[] }

function IntegrationRow({ it, onSaved }: { it: Integration; onSaved: () => void }) {
  const toast = useToast()
  const [url, setUrl] = useState(it.baseUrl ?? '')
  const [user, setUser] = useState(it.username ?? '')
  const [secret, setSecret] = useState('')
  const isTmdb = it.service === 'tmdb'
  const isQbit = it.service === 'qbittorrent'
  const save = async () => {
    try { await api(`/integrations/${it.service}`, { method: 'PUT', json: { baseUrl: url, username: user, secret, enabled: true } }); toast('Salvo'); setSecret(''); onSaved() }
    catch (e) { toast((e as Error).message, 'err') }
  }
  const test = async () => {
    const r = await api<{ ok: boolean; message: string }>(`/integrations/${it.service}/test`, { method: 'POST' })
    toast(`${it.label}: ${r.message}`, r.ok ? 'ok' : 'err')
  }
  return (
    <div className="rounded-lg bg-surface p-4">
      <div className="mb-2 flex items-center justify-between">
        <span className="font-medium">{it.label}</span>
        <span className={`text-xs ${it.configured ? 'text-emerald-400' : 'text-zinc-500'}`}>{it.configured ? `configurado (${it.source})` : 'não configurado'}</span>
      </div>
      <div className="grid gap-2 md:grid-cols-4">
        {!isTmdb && <input className={input} placeholder="URL (ex.: http://prowlarr:9696)" value={url} onChange={(e) => setUrl(e.target.value)} />}
        {isQbit && <input className={input} placeholder="Usuário" value={user} onChange={(e) => setUser(e.target.value)} />}
        <input className={input} type="password" placeholder={it.hasSecret ? '•••••• (deixe vazio para manter)' : isQbit ? 'Senha' : 'Chave de API'} value={secret} onChange={(e) => setSecret(e.target.value)} />
        <div className="flex gap-2"><button className={btn} onClick={save}>Salvar</button><button className={btnGhost} onClick={test}>Testar</button></div>
      </div>
    </div>
  )
}

function AddIndexer({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const toast = useToast()
  const schema = useAsync(() => api<Schema[]>('/indexers/schema'), [])
  const [filter, setFilter] = useState('')
  const [sel, setSel] = useState<Schema | null>(null)
  const [vals, setVals] = useState<Record<string, string>>({})
  const add = async () => {
    try { await api('/indexers', { method: 'POST', json: { definitionName: sel!.definitionName, name: sel!.name, fields: vals } }); toast('Indexador adicionado'); onDone() }
    catch (e) { toast((e as Error).message, 'err') }
  }
  const editable = sel?.fields.filter((f) => ['textbox', 'password'].includes(f.type) && !f.name.startsWith('definitionFile') && !f.name.includes('.')) ?? []
  return (
    <Modal title="Adicionar indexador" onClose={onClose}>
      {!sel ? (
        <>
          <input className={input + ' mb-2'} placeholder="Filtrar…" value={filter} onChange={(e) => setFilter(e.target.value)} />
          {schema.loading ? <Spinner /> : schema.error ? <Notice text={schema.error} /> : (
            <ul className="max-h-72 overflow-auto text-sm">
              {schema.data?.filter((s) => s.name.toLowerCase().includes(filter.toLowerCase())).slice(0, 100).map((s) => (
                <li key={s.definitionName} className="cursor-pointer px-2 py-1.5 hover:bg-surface2" onClick={() => setSel(s)}>{s.name} <span className="text-xs text-zinc-500">{s.privacy} · {s.protocol}</span></li>
              ))}
            </ul>
          )}
        </>
      ) : (
        <>
          <p className="mb-2 font-medium">{sel.name} <span className="text-xs text-zinc-500">{sel.privacy}</span></p>
          {editable.length === 0 && <p className="mb-3 text-sm text-zinc-400">Este indexador não precisa de configuração. Basta adicionar.</p>}
          {editable.map((f) => (
            <input key={f.name} className={input + ' mb-2'} type={f.type === 'password' ? 'password' : 'text'} placeholder={f.label} value={vals[f.name] ?? ''} onChange={(e) => setVals({ ...vals, [f.name]: e.target.value })} />
          ))}
          <div className="flex gap-2"><button className={btn} onClick={add}>Adicionar</button><button className={btnGhost} onClick={() => setSel(null)}>Voltar</button></div>
        </>
      )}
    </Modal>
  )
}

/** Fontes de filmes e séries que também têm anime; as protegidas pelo Cloudflare entram pelo FlareSolverr. */
function SuggestedSources({ onAdded }: { onAdded: () => void }) {
  const toast = useToast()
  const list = useAsync(() => api<IndexerSuggestion[]>('/indexers/suggestions'), [])
  const [busy, setBusy] = useState<string | null>(null)
  if (!list.data) return list.error ? <Notice text={list.error} /> : null
  const pending = list.data.filter((s) => !s.added)
  const add = async (s: IndexerSuggestion) => {
    setBusy(s.definitionName)
    try {
      await api('/indexers', { method: 'POST', json: { definitionName: s.definitionName, name: s.name, fields: {} } })
      toast(`${s.name} adicionado`); list.reload(); onAdded()
    } catch (e) { toast((e as Error).message, 'err') } finally { setBusy(null) }
  }
  return (
    <div className="mb-4 rounded-xl border border-line bg-surface/60 p-4">
      <h3 className="font-semibold">Fontes de filmes e séries para animes</h3>
      <p className="mb-3 text-xs text-zinc-400">
        Muitos animes, principalmente os filmes, estão em sites gerais e não só nos de anime. A busca de anime consulta essas fontes
        (dá para desligar na própria busca). As marcadas com <span className="text-amber-300">Cloudflare</span> usam o FlareSolverr,
        configurado automaticamente no Prowlarr.
      </p>
      {pending.length === 0 ? <p className="text-sm text-emerald-400">Todas as fontes sugeridas já foram adicionadas.</p> : (
        <div className="flex flex-wrap gap-2">
          {pending.map((s) => (
            <button key={s.definitionName} className={btnGhost + ' !flex-col !items-start text-left'} disabled={busy != null} onClick={() => add(s)} title={s.description}>
              <span className="text-sm font-medium">{busy === s.definitionName ? 'Adicionando…' : `+ ${s.name}`}
                {s.cloudflare && <span className="ml-2 rounded bg-amber-500/15 px-1.5 text-[10px] font-semibold text-amber-300">Cloudflare</span>}</span>
              <span className="text-[11px] text-zinc-500">{s.description}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

type Accel = {
  mode: 'auto' | 'cpu'
  active: { kind: 'VAAPI' | 'NVENC' | 'CPU'; device?: string; label: string }
  available: { kind: string; device?: string; label: string }[]
}

function PlaybackSettings() {
  const toast = useToast()
  const { data, setData } = useAsync(() => api<Accel>('/library/accel'), [])
  const [busy, setBusy] = useState(false)
  if (!data) return null
  const save = async (json: { mode?: string; redetect?: boolean }, ok: string) => {
    setBusy(true)
    try { setData(await api<Accel>('/library/accel', { method: 'PUT', json })); toast(ok) }
    catch (e) { toast((e as Error).message, 'err') }
    finally { setBusy(false) }
  }
  return (
    <div className="mb-8">
      <h2 className="mb-2 text-lg font-semibold">Reprodução</h2>
      <div className="glass rounded-2xl p-4">
        <label className="mb-1 block text-sm font-medium">Aceleração de vídeo</label>
        <p className="mb-3 text-xs text-zinc-400">
          Vídeos que o navegador não toca direto (como HEVC 10 bits) são convertidos no servidor. Pela GPU, a conversão quase não usa o processador;
          sem GPU, o processador converte em ritmo limitado, só um pouco à frente do que está sendo assistido.
        </p>
        <div className="flex flex-wrap items-center gap-3">
          <select value={data.mode} disabled={busy} onChange={(e) => save({ mode: e.target.value }, 'Aceleração de vídeo atualizada')} className={input + ' !w-auto'}>
            <option value="auto">Automática (usa a GPU quando houver)</option>
            <option value="cpu">Desligada (sempre o processador)</option>
          </select>
          <button className={btnGhost} disabled={busy} onClick={() => save({ redetect: true }, 'Detecção concluída')}>Detectar GPU novamente</button>
        </div>
        <p className="mt-3 text-sm">Em uso agora: <span className={data.active.kind === 'CPU' ? 'text-amber-400' : 'text-emerald-400'}>{data.active.label}</span></p>
        <p className="mt-1 text-xs text-zinc-500">
          {data.available.length
            ? `GPUs disponíveis: ${data.available.map((a) => a.label).join(', ')}. A conversão em andamento continua como começou; a mudança vale ao abrir ou pular o vídeo.`
            : 'Nenhuma GPU disponível para o servidor. Para usar a GPU integrada (Intel/AMD) ou NVIDIA, ative o arquivo docker-compose correspondente (veja o README).'}
        </p>
      </div>
    </div>
  )
}

export default function Settings() {
  const toast = useToast()
  const ints = useAsync(() => api<Integration[]>('/integrations'), [])
  const idx = useAsync(() => api<Indexer[]>('/indexers'), [])
  const [adding, setAdding] = useState(false)
  const act = async (fn: () => Promise<unknown>, ok?: string) => {
    try { await fn(); if (ok) toast(ok); idx.reload() } catch (e) { toast((e as Error).message, 'err') }
  }
  return (
    <div>
      <PageTitle sub="Integrações e indexadores">Configurações</PageTitle>
      {tvBridge()?.changeServer && (
        <div className="mb-8 flex flex-wrap items-center gap-3 rounded-xl border border-line bg-surface/60 p-4">
          <div className="min-w-0 flex-1">
            <h2 className="text-lg font-semibold">Aparelho de TV</h2>
            <p className="text-sm text-zinc-400">Conectado ao servidor {tvBridge()?.serverAddress?.() ?? ''}. Troque se o PC mudou de endereço.</p>
          </div>
          <button className={btnGhost} onClick={() => tvBridge()?.changeServer?.()}>Trocar servidor</button>
        </div>
      )}
      <h2 className="mb-2 text-lg font-semibold">Integrações</h2>
      <p className="mb-3 text-sm text-zinc-400">Credenciais são guardadas cifradas no banco. Chaves do Prowlarr/Sonarr/Radarr são lidas automaticamente do config.xml quando disponível.</p>
      <div className="mb-8 space-y-3">{ints.loading ? <Spinner /> : ints.data?.map((i) => <IntegrationRow key={i.service} it={i} onSaved={ints.reload} />)}</div>

      <AddonsCard />
      <PlaybackSettings />

      <div className="mb-2 flex items-center justify-between">
        <h2 className="text-lg font-semibold">Indexadores (Prowlarr)</h2>
        <button className={btn} onClick={() => setAdding(true)}>+ Adicionar</button>
      </div>
      {idx.error && <Notice text={idx.error} />}
      {!idx.error && <SuggestedSources onAdded={idx.reload} />}
      {idx.data?.length === 0 && <p className="text-sm text-zinc-500">Nenhum indexador cadastrado.</p>}
      <div className="space-y-2">
        {idx.data?.map((i) => (
          <div key={i.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-surface p-3">
            <div>
              <span className="font-medium">{i.name}</span>
              <span className="ml-2 text-xs text-zinc-500">{i.privacy} · {i.protocol}</span>
              <span className={`ml-2 text-xs ${i.failing ? 'text-red-400' : 'text-emerald-400'}`}>{i.failing ? 'com falhas' : 'ok'}</span>
              {i.flareSolverr && <span className="ml-2 text-xs text-amber-300" title="Passa pelo FlareSolverr por causa do Cloudflare">via FlareSolverr</span>}
            </div>
            <div className="flex items-center gap-2">
              <label className="flex items-center gap-1 text-sm"><input type="checkbox" checked={i.enabled} onChange={(e) => act(() => api(`/indexers/${i.id}/enabled`, { method: 'PUT', json: { enabled: e.target.checked } }))} /> Ativo</label>
              <button className={btnGhost} onClick={async () => {
                try { const r = await api<{ ok: boolean; message: string }>(`/indexers/${i.id}/test`, { method: 'POST' }); toast(`${i.name}: ${r.message}`, r.ok ? 'ok' : 'err'); idx.reload() }
                catch (e) { toast((e as Error).message, 'err') }
              }}>Testar</button>
              <button className={btnGhost} onClick={() => confirm(`Remover ${i.name}?`) && act(() => api(`/indexers/${i.id}`, { method: 'DELETE' }), 'Removido')}>Remover</button>
            </div>
          </div>
        ))}
      </div>
      {adding && <AddIndexer onClose={() => setAdding(false)} onDone={() => { setAdding(false); idx.reload() }} />}
    </div>
  )
}
