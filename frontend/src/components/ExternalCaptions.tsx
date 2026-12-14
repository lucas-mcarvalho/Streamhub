import { useEffect, useRef, useState } from 'react'
import { externalList, type Caption, type EpisodeKey } from '../lib/addons'
import { parseVtt, type Cue } from '../lib/subtitles'

export function useCaptions(id: string, key: EpisodeKey | undefined, ready: boolean, auto: boolean,
                            activate: (cues: Cue[]) => void) {
  const [options, setOptions] = useState<Caption[]>([])
  const [status, setStatus] = useState('')
  const [files, setFiles] = useState<Cue[]>([])
  const sequence = useRef(0)
  const selected = useRef(false)
  const current = useRef(activate)
  current.current = activate
  function manual() { selected.current = true; sequence.current++ }
  async function load(source: Caption | File) {
    const request = ++sequence.current
    setStatus('Carregando legenda…')
    try {
      let text: string
      if ('url' in source) {
        const r = await fetch(source.url, { credentials:'omit', referrerPolicy:'no-referrer', signal:AbortSignal.timeout(8000) })
        if (!r.ok) throw new Error()
        text = await r.text()
      } else {
        if (source.size > 4000000) throw new Error()
        text = await source.text()
      }
      if (request !== sequence.current) return
      const parsed = text.length <= 4000000 ? parseVtt(text) : []
      if (!parsed.length) throw new Error()
      setFiles(parsed)
      current.current(parsed)
      setStatus('Carregada · ' + source.name)
    } catch {
      if (request === sequence.current) setStatus('Falha ao ler a legenda. Escolha outra em SRT ou VTT.')
    }
  }
  useEffect(() => {
    selected.current = false
    setOptions([]); setStatus(''); setFiles([])
    return () => { sequence.current++ }
  }, [id])
  useEffect(() => {
    if (!ready || !key || selected.current) return
    let closed = false
    setStatus('Buscando no OpenSubtitles…')
    externalList(key).then(list => {
      if (closed) return
      setOptions(list)
      if (selected.current) return
      if (auto && list[0]?.br) void load(list[0])
      else setStatus(list[0]?.br ? 'PT-BR disponível' : list.length ? 'Português sem confirmação de PT-BR' : 'Sem legenda em português no OpenSubtitles')
    }).catch(() => { if (!closed && !selected.current) setStatus('Busca de legendas indisponível') })
    return () => { closed = true }
  }, [id, ready, auto, key?.anime, key?.ep, key?.movie, key?.imdb])
  const panel = <div className="space-y-2 border-t border-white/10 px-3 py-3 text-xs">
    <p className="font-semibold text-accent-400">Legendas externas</p>
    {status && <p role="status" className="break-words text-zinc-300">{status}</p>}
    {options.map((o,i) => <button key={i} className="block w-full break-words rounded bg-white/10 p-2 text-left hover:bg-white/20"
      onClick={() => { manual(); void load(o) }}>{o.br ? 'PT-BR' : 'PT'} · {o.name}</button>)}
    <label className="block">Abrir SRT ou VTT
      <input type="file" className="mt-1 w-full" accept=".srt,.vtt" onChange={e => {
        const f = e.target.files?.[0]
        if (f) { manual(); void load(f) }
        e.target.value = ''
      }} />
    </label>
  </div>
  return { manual, panel, files }
}
