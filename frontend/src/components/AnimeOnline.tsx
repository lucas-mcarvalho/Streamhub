import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { useCaptions } from './ExternalCaptions'
import type { EpisodeKey } from '../lib/addons'
import { Play } from 'lucide-react'
import { type CatalogItem, type Release } from '../api'
import { animePreset, preference, installed, save, verify, searchAddon, dimensions, type Addon, type Source } from '../lib/addons'
import { btn, btnGhost, input, Modal } from './ui'

export function AddonSettings() {
  const [list, setList] = useState(installed)
  const [url, setUrl] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  function update(next: Addon[]) {
    save(next)
    setList(next)
    setMessage('')
  }
  async function check(raw: string, test = false) {
    setBusy(true)
    setMessage('Verificando link…')
    try {
      const addon = await verify(raw)
      const found = list.find(a => a.url === addon.url)
      if (found && !test) throw new Error('Esse link já está instalado')
      update(found ? list.map(a => a === found ? { ...addon, enabled: a.enabled } : a) : [...list, addon])
      if (!test) setUrl('')
      setMessage(addon.name + (test ? ' · Manifesto compatível' : ' · Instalado'))
    } catch (e) { setMessage((e as Error).message) }
    finally { setBusy(false) }
  }
  return <section className="glass mb-8 space-y-3 rounded-2xl p-5">
    <h2 className="font-display text-xl font-semibold">Addons de anime</h2>
    <p className="text-sm text-zinc-400">Use apenas addons confiáveis. Os links ficam neste navegador. O addon recebe a consulta do episódio e o ani.zip pode receber o ID do anime.</p>
    <form className="flex flex-wrap gap-2" onSubmit={e => { e.preventDefault(); check(url) }}>
      <input type="password" autoComplete="off" className={input + ' min-w-48 flex-1'} aria-label="Link do addon" placeholder="https://…/manifest.json" value={url} onChange={e => setUrl(e.target.value)} disabled={busy} />
      <button className={btn} disabled={busy || !url.trim()}>Verificar e instalar</button>
    </form>
    {!list.some(a => a.url === animePreset.url) && <button className={btnGhost} disabled={busy} onClick={() => check(animePreset.url)}>Adicionar Nyaa.si e outras fontes via Torrentio</button>}
    <p role="status" className="text-sm text-accent-400">{message}</p>
    {list.map(a => <div key={a.url} className="flex flex-wrap items-center gap-2 border-t border-line pt-3">
      <label className="flex flex-1 items-center gap-2"><input type="checkbox" disabled={busy} checked={a.enabled} onChange={() => update(list.map(x => x === a ? {...a, enabled: !a.enabled} : x))} />
        <span>{a.name}<small className="block text-zinc-400">{new URL(a.url).host}</small></span></label>
      <button className={btnGhost} disabled={busy} onClick={() => check(a.url, true)}>Testar</button>
      <button className={btnGhost} disabled={busy} onClick={() => update(list.filter(x => x !== a))}>Remover</button>
    </div>)}
  </section>
}

function DirectVideo({ source, ended, episode }: { episode: EpisodeKey, source: Source, ended: () => void }) {
  const ref = useRef<HTMLVideoElement>(null)
  const [enabled, setEnabled] = useState(true)
  const [delay, setDelay] = useState(0)
  const ext = useCaptions(source.url!, episode, true, true, () => setEnabled(true))
  const track = useRef<TextTrack>()
  useEffect(() => {
    if (!ref.current || !ext.files.length) return
    const t = track.current ??= ref.current.addTextTrack('subtitles', 'Externa', 'pt')
    t.mode = enabled ? 'showing' : 'disabled'
    if (!enabled) return
    for (const c of ext.files) {
      if (c.end + delay > 0) t.addCue(new VTTCue(Math.max(0, c.start + delay), c.end + delay, c.text))
    }
    return () => {
      t.mode = 'hidden'
      while (t.cues?.length) t.removeCue(t.cues[0])
      t.mode = 'disabled'
    }
  }, [ext.files, delay, enabled])
  const [status, setStatus] = useState('Abrindo vídeo…')
  useEffect(() => {
    const v = ref.current!
    const url = source.url!
    let closed = false
    let destroy: (() => void) | undefined
    const fail = () => setStatus('Não foi possível reproduzir este link. Tente outra fonte.')
    v.onerror = fail
    if (/\.m3u8($|\?)/i.test(url) && !v.canPlayType('application/vnd.apple.mpegurl')) {
      import('hls.js').then(({default: Hls}) => {
        if (closed) return
        if (!Hls.isSupported()) return fail()
        const hls = new Hls()
        destroy = () => hls.destroy()
        hls.on(Hls.Events.ERROR, (_, data) => { if (data.fatal) fail() })
        hls.loadSource(url)
        hls.attachMedia(v)
      }).catch(fail)
    } else v.src = url
    return () => { closed = true; v.onerror = null; destroy?.(); v.removeAttribute('src'); v.load() }
  }, [source])
  const measure = () => {
    const v = ref.current!
    setStatus(dimensions(v.videoWidth, v.videoHeight, source.quality))
  }
  return <>
    <video ref={ref} controls autoPlay playsInline onLoadedMetadata={measure} onResize={measure} onEnded={ended} className="aspect-video w-full rounded-xl bg-black" />
    <p role="status" className="my-3 text-sm">{status}</p>
    <details className="mb-3 text-sm">
      <summary className="cursor-pointer">Legendas externas e sincronização</summary>
      {ext.panel}
      <button className={btnGhost} onClick={() => { ext.manual(); setEnabled(!enabled) }}>{enabled ? 'Desativar' : 'Ativar'}</button>
      <button className={btnGhost} onClick={() => setDelay(delay - 0.5)}>Adiantar</button> {delay} s <button className={btnGhost} onClick={() => setDelay(delay + 0.5)}>Atrasar</button>
    </details>
  </>
}

type Result = { sources?: Source[], error?: string }
export default function AnimeOnline({ item, onClose, onTorrent }: {
  item: CatalogItem, onClose: () => void, onTorrent: (r: Release) => void
}) {
  const [addons] = useState(() => installed().filter(a => a.enabled))
  const requested = Number(new URLSearchParams(window.location.search).get('ep'))
  const first = Number.isInteger(requested) && requested > 0 && requested <= (item.episodes || 9999) ? requested : 1
  const [ep, setEp] = useState(first)
  const [draft, setDraft] = useState(String(first))
  const [results, setResults] = useState<Record<string, Result>>({})
  const [playing, setPlaying] = useState<Source>()
  const [filter, setFilter] = useState('')
  const [q, setQ] = useState(0)
  const [preferred, setPreferred] = useState(false)
  const movie = item.format === 'MOVIE'
  const max = item.episodes || 9999
  function select(n: number) {
    if (!Number.isInteger(n) || n < 1 || n > max) return
    if (ep !== n) setResults({})
    setPlaying(undefined)
    setEp(n)
    setDraft(String(n))
  }
  useEffect(() => {
    let active = true
    for (const a of addons) {
      const report = (r: Result) => { if (active) setResults(prev => ({ ...prev, [a.url]: r })) }
      searchAddon(a, item.id, ep, movie).then(sources => report({ sources })).catch(e => report({ error: e.message }))
    }
    return () => { active = false }
  }, [addons, item.id, ep, movie])
  return <Modal wide title={item.title + (movie ? '' : ' · Ep. ' + ep)} onClose={onClose}>
    {!addons.length ? <Link className={btn} to="/settings">Configurar addons de anime</Link> : playing ? <>
      <DirectVideo episode={{ anime:item.id, ep, movie }} source={playing} ended={() => { if (!movie && ep < max) select(ep + 1) }} />
      <button className={btnGhost} onClick={() => setPlaying(undefined)}>Trocar fonte</button>
      {!movie && ep < max && <button className={btn + ' ml-2'} onClick={() => select(ep + 1)}>Próximo episódio</button>}
    </> : <>
      <div className="mb-3 flex flex-wrap items-center gap-2">
        {!movie && <form className="flex items-center gap-2" onSubmit={e => { e.preventDefault(); select(Number(draft)) }}>
          <button type="button" className={btnGhost} disabled={ep <= 1} onClick={() => select(ep-1)}>−</button>
          <input aria-label="Episódio" className={input + ' max-w-24'} required type="number" min={1} max={max} value={draft} onChange={e => setDraft(e.target.value)} />
          <button type="button" className={btnGhost} disabled={ep >= max} onClick={() => select(ep+1)}>+</button>
          <button className={btn}>Buscar</button>
        </form>}
        <select className={input + ' max-w-36'} aria-label="Resolução anunciada" disabled={preferred} value={preferred ? 1080 : q} onChange={e => setQ(Number(e.target.value))}>
          <option value="0">Qualidade</option>{[2160,1440,1080,720,480,360].map(n => <option key={n} value={n}>{n}p</option>)}
        </select>
        <input aria-label="Filtrar fontes" className={input + ' min-w-32 flex-1'} placeholder="PT-BR, Dub, Leg…" value={filter} onChange={e => setFilter(e.target.value)} />
      </div>
      <label className="mb-2 flex items-center gap-2 text-sm">
        <input type="checkbox" checked={preferred} onChange={e => setPreferred(e.target.checked)} />
        Só 1080p com indicação de PT-BR
      </label>
      <p className="text-xs text-zinc-400">Qualidade anunciada pelo addon. A busca de legendas usa o ID do episódio no OpenSubtitles. O player mostra as dimensões reais.</p>
      {addons.map(a => {
        const r = results[a.url]
        const visible = r?.sources?.filter(s => (preferred ? preference(s) === 6 : !q || s.quality === q)
          && s.label.toLowerCase().includes(filter.trim().toLowerCase()))
          .sort((a,b) => preference(b) - preference(a))
        return <section className="mt-4 space-y-2" key={a.url}>
          <h3 className="font-semibold text-accent-400">{a.name}</h3>
          {!visible?.length && <p className="text-sm text-zinc-400">{!r ? 'Consultando…' : r.error || (r.sources?.length ? 'Nenhum resultado com esses filtros' : 'Nenhuma fonte compatível')}</p>}
          {visible?.map((s, i) => <button key={i} className="flex w-full items-center gap-3 rounded-xl border border-line bg-surface2/60 p-3 text-left hover:border-accent-400" onClick={() => s.release ? onTorrent(s.release) : setPlaying(s)}>
            <Play size={16} className="shrink-0 text-accent-400" />
            <span className="min-w-0 break-words text-sm"><b>{s.url ? 'Direto' : 'Torrent'} · {s.quality ? s.quality + 'p' : 'Qualidade desconhecida'}</b><br/>{s.label}</span>
          </button>)}
        </section>
      })}
    </>}
  </Modal>
}
