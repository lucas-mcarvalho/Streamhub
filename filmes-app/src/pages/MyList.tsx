import { useEffect, useState, type CSSProperties } from 'react'
import { Link } from 'react-router-dom'
import { Bookmark } from 'lucide-react'
import { HISTORY_KEY, LIST_KEY, useStored, type Progress, type Saved } from '../lib/store'
import { Grid, PageHeader, Poster } from '../components/cards'
import { btn } from '../components/ui'

const linkOf = (ref: string) => `/titulo/${ref.split('|').map(encodeURIComponent).join('/')}`

/** a cascata é só na primeira vez que a lista aparece */
let entered = false

export default function MyList() {
  const [first] = useState(!entered)
  useEffect(() => { entered = true }, [])
  const [list] = useStored<Saved[]>(LIST_KEY, [])
  const [history] = useStored<Record<string, Progress>>(HISTORY_KEY, {})
  return (
    <div className="animate-fade">
      <PageHeader title="Minha lista" sub={list.length ? `${list.length} ${list.length === 1 ? 'título' : 'títulos'}` : undefined} />
      {list.length === 0 ? (
        <div className="flex flex-col items-center px-8 pt-20 text-center">
          <span className="grid h-16 w-16 place-items-center rounded-full bg-accent-500/15 text-accent-400"><Bookmark size={28} /></span>
          <p className="mt-4 font-bold">Sua lista está vazia</p>
          <p className="mt-1 text-sm text-muted">Toque em “+” na página de um filme ou série para guardar aqui o que quer assistir.</p>
          <Link to="/buscar" className={btn + ' mt-5'}>Procurar filmes e séries</Link>
        </div>
      ) : (
        <div className="pt-4">
          <Grid>
            {list.map((s, i) => {
              const p = history[s.ref]
              return <div key={s.ref} className={first && i < 18 ? 'cascade' : undefined} style={{ '--i': i } as CSSProperties}><Poster wide to={linkOf(s.ref)} title={s.title} cover={s.cover}
                sub={p ? (p.episode != null ? (p.finished ? 'Próximo episódio' : p.episodeTitle?.split(' · ').slice(0, 2).join(' ') ?? 'Em andamento') : p.finished ? 'Visto' : 'Em andamento') : s.ref.startsWith('movie|') ? 'Filme' : 'Série'} /></div>
            })}
          </Grid>
        </div>
      )}
    </div>
  )
}
