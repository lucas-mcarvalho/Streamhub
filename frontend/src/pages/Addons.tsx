import { useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { motion } from 'framer-motion'
import { ArrowDown, ArrowUp, Check, Compass, Download, ExternalLink, LayoutGrid, Plus, Puzzle, RefreshCw, Search, Settings2, Trash2 } from 'lucide-react'
import { api, metaToItem, type AddonCatalog, type AddonInfo, type MetaPreview, type StoreSection } from '../api'
import { btn, btnGhost, input, Notice, PageTitle, Spinner } from '../components/ui'
import CatalogRow from '../components/CatalogRow'
import { useToast } from '../components/Toast'
import { useAsync } from '../hooks'

const RESOURCE: Record<string, string> = { catalog: 'Catálogos', meta: 'Metadados', stream: 'Fontes', subtitles: 'Legendas', addon_catalog: 'Loja de addons' }
const TYPE: Record<string, string> = { movie: 'Filmes', series: 'Séries', anime: 'Animes', channel: 'Canais', tv: 'TV' }
const typeName = (t: string) => TYPE[t] ?? t

function ResourcePills({ resources }: { resources: string[] }) {
  return (
    <div className="flex flex-wrap gap-1">
      {resources.map((r) => (
        <span key={r} className={`rounded px-1.5 py-0.5 text-[10px] font-bold uppercase tracking-wide ${r === 'stream' ? 'bg-emerald-500/20 text-emerald-300' : r === 'subtitles' ? 'bg-sky-500/20 text-sky-300' : 'bg-white/10 text-zinc-300'}`}>{RESOURCE[r] ?? r}</span>
      ))}
    </div>
  )
}

function Logo({ src, name }: { src?: string; name: string }) {
  const [bad, setBad] = useState(false)
  return src && !bad
    ? <img src={src} alt="" className="h-12 w-12 shrink-0 rounded-xl bg-black/30 object-contain p-1" onError={() => setBad(true)} />
    : <span className="grid h-12 w-12 shrink-0 place-items-center rounded-xl bg-accent-600/20 font-display text-xl text-accent-300">{name.slice(0, 1).toUpperCase()}</span>
}

/** Fileira de um catálogo de addon. */
function AddonRow({ c }: { c: AddonCatalog }) {
  const { data, loading, error } = useAsync(() => api<MetaPreview[]>(`/addons/catalog?addon=${c.addonId}&type=${encodeURIComponent(c.type)}&id=${encodeURIComponent(c.id)}`), [c.addonId, c.type, c.id])
  if (!loading && !error && (data ?? []).length === 0) return null
  return <CatalogRow title={`${c.name} · ${c.addonName}`} items={(data ?? []).map(metaToItem)} loading={loading} error={error} />
}

function Explore() {
  const cats = useAsync(() => api<AddonCatalog[]>('/addons/catalogs'), [])
  const [type, setType] = useState('')
  const [q, setQ] = useState('')
  const [query, setQuery] = useState('')
  const found = useAsync(() => (query ? api<{ addonId: number; addonName: string; type: string; catalogName: string; items: MetaPreview[]; error?: string }[]>(`/addons/search?q=${encodeURIComponent(query)}`) : Promise.resolve([])), [query])
  const browsable = (cats.data ?? []).filter((c) => c.browsable)
  const types = [...new Set(browsable.map((c) => c.type))]
  const active = type || types[0]
  if (cats.loading) return <Spinner />
  if (cats.error) return <Notice text={cats.error} />
  if (browsable.length === 0 && !(cats.data ?? []).some((c) => c.searchable)) {
    return <Notice text="Nenhum addon com catálogo instalado. Em Descobrir, instale o Cinemeta (catálogo oficial de filmes e séries) ou outro de sua preferência." />
  }
  return (
    <div>
      <form className="mb-6 flex gap-2" onSubmit={(e) => { e.preventDefault(); setQuery(q.trim()) }}>
        <div className="relative flex-1">
          <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-zinc-500" />
          <input className={input + ' !pl-9'} value={q} onChange={(e) => { setQ(e.target.value); if (!e.target.value) setQuery('') }} placeholder="Buscar nos catálogos dos addons" />
        </div>
        <button className={btn}><Search size={16} />Buscar</button>
      </form>
      {query ? (
        found.loading ? <Spinner /> : (found.data ?? []).length === 0 ? <p className="text-sm text-zinc-500">Nada encontrado nos addons.</p>
          : (found.data ?? []).map((s) => <CatalogRow key={s.addonId + s.type + s.catalogName} title={`${s.catalogName} · ${s.addonName} (${typeName(s.type)})`} items={s.items.map(metaToItem)} error={s.error} />)
      ) : (
        <>
          <div className="mb-6 flex flex-wrap gap-1.5">
            {types.map((t) => (
              <button key={t} onClick={() => setType(t)}
                className={`rounded-full px-4 py-1.5 text-sm font-semibold transition ${active === t ? 'bg-accent-600 text-white' : 'bg-surface2/70 text-zinc-300 hover:bg-surface2'}`}>{typeName(t)}</button>
            ))}
          </div>
          {browsable.filter((c) => c.type === active).map((c) => <AddonRow key={`${c.addonId}|${c.type}|${c.id}`} c={c} />)}
        </>
      )}
    </div>
  )
}

function Manage() {
  const toast = useToast()
  const list = useAsync(() => api<AddonInfo[]>('/addons'), [])
  const [url, setUrl] = useState('')
  const [busy, setBusy] = useState<string>()
  const run = async (key: string, fn: () => Promise<unknown>, ok?: string) => {
    setBusy(key)
    try { await fn(); if (ok) toast(ok); list.reload() } catch (e) { toast((e as Error).message, 'err') } finally { setBusy(undefined) }
  }
  const install = (e: React.FormEvent) => {
    e.preventDefault()
    if (!url.trim()) return
    run('install', async () => { await api('/addons', { method: 'POST', json: { url } }); setUrl('') }, 'Addon instalado')
  }
  const configure = (a: AddonInfo) => run('cfg' + a.id, async () => {
    const r = await api<{ url: string }>(`/addons/${a.id}/configure`)
    window.open(r.url, '_blank', 'noopener')
  })
  const addons = list.data ?? []
  return (
    <div className="space-y-6">
      <form onSubmit={install} className="glass rounded-2xl p-4">
        <label className="mb-2 block text-sm font-semibold">Instalar pelo endereço</label>
        <div className="flex flex-col gap-2 sm:flex-row">
          <input className={input} value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://…/manifest.json ou stremio://…" aria-label="Endereço do addon" />
          <button className={btn + ' shrink-0'} disabled={busy === 'install' || !url.trim()}><Plus size={16} />{busy === 'install' ? 'Instalando…' : 'Instalar'}</button>
        </div>
        <p className="mt-2 text-xs text-zinc-500">
          Funciona com os addons do Stremio e do Nuvio (o mesmo protocolo). Addons configuráveis (com conta de debrid, idioma, qualidade…) geram um
          endereço próprio na página de configuração: cole esse endereço aqui. Ele fica guardado cifrado no servidor.
        </p>
      </form>
      {list.loading ? <Spinner /> : list.error ? <Notice text={list.error} /> : addons.length === 0 ? (
        <p className="text-sm text-zinc-500">Nenhum addon instalado ainda. Veja sugestões em Descobrir.</p>
      ) : (
        <ul className="space-y-2">
          {addons.map((a, i) => (
            <motion.li key={a.id} layout className={`glass flex flex-col gap-3 rounded-2xl p-4 sm:flex-row sm:items-center ${a.enabled ? '' : 'opacity-60'}`}>
              <Logo src={a.logo} name={a.name} />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-baseline gap-2">
                  <span className="font-semibold">{a.name}</span>
                  {a.version && <span className="text-xs text-zinc-500">v{a.version}</span>}
                  {a.host && <span className="text-xs text-zinc-500">{a.host}</span>}
                </div>
                {a.description && <p className="line-clamp-2 text-xs text-zinc-400">{a.description}</p>}
                <div className="mt-1.5"><ResourcePills resources={a.resources} /></div>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                <label className="mr-1 inline-flex cursor-pointer items-center gap-1.5 text-xs" title="Desligado, o addon não é consultado">
                  <input type="checkbox" className="accent-accent-500" checked={a.enabled} disabled={!!busy}
                    onChange={(e) => run('en' + a.id, () => api(`/addons/${a.id}`, { method: 'PATCH', json: { enabled: e.target.checked } }))} />Ativo
                </label>
                <button className={btnGhost + ' !px-2'} title="Subir (a ordem decide de quem vêm os dados do título)" disabled={i === 0 || !!busy} onClick={() => run('up' + a.id, () => api(`/addons/${a.id}/move`, { method: 'POST', json: { dir: -1 } }))}><ArrowUp size={14} /></button>
                <button className={btnGhost + ' !px-2'} title="Descer" disabled={i === addons.length - 1 || !!busy} onClick={() => run('dn' + a.id, () => api(`/addons/${a.id}/move`, { method: 'POST', json: { dir: 1 } }))}><ArrowDown size={14} /></button>
                <button className={btnGhost + ' !px-2'} title="Atualizar o manifest" disabled={!!busy} onClick={() => run('rf' + a.id, () => api(`/addons/${a.id}/refresh`, { method: 'POST' }), 'Addon atualizado')}><RefreshCw size={14} className={busy === 'rf' + a.id ? 'animate-spin' : ''} /></button>
                {a.configurable && <button className={btnGhost + ' !px-2'} title="Abrir a configuração do addon" disabled={!!busy} onClick={() => configure(a)}><Settings2 size={14} /></button>}
                <button className={btnGhost + ' !px-2 text-red-300'} title="Remover" disabled={!!busy}
                  onClick={() => { if (confirm(`Remover o addon "${a.name}"?`)) run('rm' + a.id, () => api(`/addons/${a.id}`, { method: 'DELETE' }), 'Addon removido') }}><Trash2 size={14} /></button>
              </div>
            </motion.li>
          ))}
        </ul>
      )}
    </div>
  )
}

function Discover() {
  const toast = useToast()
  const store = useAsync(() => api<StoreSection[]>('/addons/store'), [])
  const [section, setSection] = useState<string>()
  const [res, setRes] = useState('')
  const [q, setQ] = useState('')
  const [busy, setBusy] = useState<string>()
  const [done, setDone] = useState<Set<string>>(new Set())
  const sections = store.data ?? []
  const current = sections.find((s) => s.id === section) ?? sections[0]
  const shown = useMemo(() => (current?.addons ?? []).filter((a) => (!res || a.resources.includes(res))
    && (!q || (a.name + ' ' + (a.description ?? '')).toLowerCase().includes(q.toLowerCase()))), [current, res, q])
  const install = async (url: string) => {
    setBusy(url)
    try { await api('/addons', { method: 'POST', json: { url } }); setDone((d) => new Set(d).add(url)); toast('Addon instalado') }
    catch (e) { toast((e as Error).message, 'err') } finally { setBusy(undefined) }
  }
  const base = (u: string) => u.replace(/\/manifest\.json(\?.*)?$/, '')
  if (store.loading) return <Spinner />
  if (store.error) return <Notice text={store.error} />
  return (
    <div>
      <p className="mb-4 text-sm text-zinc-400">Lista de addons publicada pelo Stremio (oficiais e da comunidade). Os addons são de terceiros: instale só os que você confia e use apenas conteúdo que você tem autorização para assistir.</p>
      <div className="mb-4 flex flex-wrap items-center gap-1.5">
        {sections.map((s) => (
          <button key={s.id} onClick={() => setSection(s.id)} className={`rounded-full px-4 py-1.5 text-sm font-semibold transition ${current?.id === s.id ? 'bg-accent-600 text-white' : 'bg-surface2/70 text-zinc-300 hover:bg-surface2'}`}>{s.name} ({s.addons.length})</button>
        ))}
        <span className="mx-1 h-4 w-px bg-line" />
        {['stream', 'catalog', 'subtitles'].map((r) => (
          <button key={r} onClick={() => setRes(res === r ? '' : r)} className={`rounded-full px-3 py-1 text-xs font-semibold transition ${res === r ? 'bg-white text-black' : 'bg-surface2/70 text-zinc-300 hover:bg-surface2'}`}>{RESOURCE[r]}</button>
        ))}
        <input className={input + ' ml-auto !w-56'} value={q} onChange={(e) => setQ(e.target.value)} placeholder="Filtrar" aria-label="Filtrar addons" />
      </div>
      <ul className="grid gap-3 md:grid-cols-2">
        {shown.map((a) => {
          const installed = a.installed || done.has(a.transportUrl)
          return (
            <li key={a.transportUrl} className="glass flex gap-3 rounded-2xl p-4">
              <Logo src={a.logo} name={a.name} />
              <div className="min-w-0 flex-1">
                <div className="font-semibold">{a.name}</div>
                <p className="line-clamp-2 text-xs text-zinc-400">{a.description}</p>
                <div className="mt-1.5 flex flex-wrap items-center gap-2"><ResourcePills resources={a.resources} /><span className="text-[11px] text-zinc-500">{a.types.map(typeName).join(', ')}</span></div>
              </div>
              <div className="flex shrink-0 flex-col items-end gap-1.5">
                {installed ? <span className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-300"><Check size={14} />Instalado</span>
                  : a.configurationRequired ? (
                    <a href={base(a.transportUrl) + '/configure'} target="_blank" rel="noreferrer noopener" className={btnGhost + ' text-xs'} title="Configure e cole o endereço gerado em Meus addons"><ExternalLink size={13} />Configurar</a>
                  ) : (
                    <button className={btn + ' !px-3 !py-1.5 text-xs'} disabled={busy === a.transportUrl} onClick={() => install(a.transportUrl)}><Download size={13} />{busy === a.transportUrl ? 'Instalando…' : 'Instalar'}</button>
                  )}
              </div>
            </li>
          )
        })}
      </ul>
      {shown.length === 0 && <p className="text-sm text-zinc-500">Nenhum addon com esses filtros.</p>}
    </div>
  )
}

const TABS = [
  { id: 'explorar', label: 'Explorar', icon: LayoutGrid },
  { id: 'meus', label: 'Meus addons', icon: Puzzle },
  { id: 'descobrir', label: 'Descobrir', icon: Compass },
] as const

/** Addons no estilo do Stremio/Nuvio: catálogos para navegar, instalação/ordem e a loja da comunidade. */
export default function Addons() {
  const [params, setParams] = useSearchParams()
  const tab = TABS.find((t) => t.id === params.get('aba'))?.id ?? 'explorar'
  return (
    <div>
      <PageTitle sub="Catálogos e fontes de addons do Stremio e do Nuvio, tocando no player do StreamHub.">Addons</PageTitle>
      <div className="mb-6 flex gap-1 border-b border-line">
        {TABS.map((t) => (
          <button key={t.id} onClick={() => setParams(t.id === 'explorar' ? {} : { aba: t.id })}
            className={`-mb-px inline-flex items-center gap-1.5 border-b-2 px-4 py-2 text-sm font-semibold transition ${tab === t.id ? 'border-accent-500 text-white' : 'border-transparent text-zinc-400 hover:text-white'}`}>
            <t.icon size={15} />{t.label}
          </button>
        ))}
      </div>
      {tab === 'explorar' ? <Explore /> : tab === 'meus' ? <Manage /> : <Discover />}
    </div>
  )
}
