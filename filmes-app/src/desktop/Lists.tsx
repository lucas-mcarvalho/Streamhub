import { useState, type ReactNode } from 'react'
import { HISTORY_KEY, LIST_KEY, removeProgress, useStored, type Progress, type Saved } from '../lib/store'
import { Chip } from '../components/ui'
import { Card, previewOf, secondary } from './parts'

export function Page({ title, head, children, empty }: { title: string; head?: ReactNode; children: ReactNode; empty?: string }) {
  return (
    <div className="min-h-screen px-12 pb-16 pt-8">
      <div className="mb-6 flex flex-wrap items-center gap-3"><h1 className="display mr-4 text-4xl">{title}</h1>{head}</div>
      {empty ? <p className="pt-24 text-center text-muted">{empty}</p> : <div className="flex flex-wrap gap-x-4 gap-y-6">{children}</div>}
    </div>
  )
}

export function MyList() {
  const [list] = useStored<Saved[]>(LIST_KEY, [])
  return (
    <Page title="Minha lista" empty={list.length ? undefined : 'Sua lista está vazia. Abra um título e escolha "Minha lista".'}>
      {list.map((s) => <Card key={s.ref} m={previewOf(s.ref, s.title, s.cover, s.banner)} />)}
    </Page>
  )
}

const FILTERS = [['', 'Tudo'], ['movie', 'Filmes'], ['series', 'Séries']] as const

const watched = (p: Progress) => p.episode != null ? (p.episodeTitle ? 'Assistido até ' + p.episodeTitle.split(' · ').slice(0, 2).join(' ') : `Assistido até EP ${p.episode}`)
  : p.finished ? 'Assistido' : p.duration ? `Assistido ${Math.round((p.position / p.duration) * 100)}%` : 'Começou a assistir'

export function History() {
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  const [filter, setFilter] = useState('')
  const [editing, setEditing] = useState(false)
  const all = Object.values(history).sort((a, b) => b.updated - a.updated)
  const list = all.filter((p) => p.ref.startsWith(filter))
  return (
    <Page title="Histórico" empty={list.length ? undefined : all.length ? 'Nada assistido neste filtro.' : 'Nada assistido ainda. O que você assistir aparece aqui.'}
      head={<>
        {FILTERS.map(([v, l]) => <Chip key={v} on={filter === v} onClick={() => setFilter(v)}>{l}</Chip>)}
        <span className="flex-1" />
        {!!all.length && <button className={secondary} onClick={() => setEditing(!editing)}>{editing ? 'Concluir' : 'Editar'}</button>}
      </>}>
      {list.map((p) => (
        <div key={p.ref} className="relative">
          <Card m={previewOf(p.ref, p.title, p.cover, p.banner)} sub={watched(p)} progress={p.finished ? 100 : p.duration ? (p.position / p.duration) * 100 : 0} />
          {editing && <button onClick={() => removeProgress(p.ref)} className="absolute right-2 top-2 rounded-full bg-accent-500 px-2.5 py-1 text-xs font-bold text-onaccent">Apagar</button>}
        </div>
      ))}
    </Page>
  )
}
