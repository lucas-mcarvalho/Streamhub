import { useEffect, useRef, useState, type ReactNode } from 'react'
import { HashRouter, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router-dom'
import { ChevronLeft, ChevronRight, CalendarDays, Flame, Heart, History as HistoryIcon, Home as HomeIcon, Puzzle, Search as SearchIcon, Settings, Star } from 'lucide-react'
import logo from './logo.png'
import Home from './Home'
import AnimePage from './Anime'
import Search from './Search'
import { History, MyList } from './Lists'
import AddonTitle from '../pages/AddonTitle'
import Addons from '../pages/Addons'
import More from '../pages/More'
import Guide from '../pages/Guide'
import Browse from '../pages/Browse'
import { backStack } from '../components/ui'
import Onboarding from '../components/Onboarding'
import DesktopPlayer from '../components/DesktopPlayer'
import { installDefaults } from '../lib/addons'
import { checkUpdate } from '../lib/update'
import { UpdateBanner } from '../components/Update'
import { applyTheme } from '../lib/theme'
import { getSettings, useSettings } from '../lib/store'

type Entry = { to: string; label: string; icon: typeof HomeIcon; guide?: string }
const NAV: Entry[] = [
  { to: '/', label: 'Início', icon: HomeIcon },
  { to: '/explorar/trending', label: 'Em alta', icon: Flame },
  { to: '/explorar/season', label: 'Temporada', icon: CalendarDays },
  { to: '/explorar/popular', label: 'Populares', icon: Star },
]
const MINE: Entry[] = [
  { to: '/lista', label: 'Minha lista', icon: Heart, guide: 'lista' },
  { to: '/historico', label: 'Histórico', icon: HistoryIcon },
  { to: '/addons', label: 'Addons', icon: Puzzle, guide: 'addons' },
  { to: '/mais', label: 'Ajustes', icon: Settings, guide: 'mais' },
]

const Item = ({ to, label, icon: Icon, guide }: Entry) => (
  <NavLink to={to} end={to === '/'} data-guide={guide}
    className={({ isActive }) => `relative flex h-10 items-center gap-3 rounded-lg px-3 text-[13px] ${isActive ? 'bg-surface2 font-bold text-fg' : 'font-medium text-muted hover:bg-surface hover:text-fg'}`}>
    {({ isActive }) => <>
      {isActive && <span className="absolute left-0 h-5 w-[3px] rounded-sm bg-accent-500" />}
      <Icon size={18} className="shrink-0" />{label}
    </>}
  </NavLink>
)

function Sidebar() {
  return (
    <nav className="fixed inset-y-0 left-0 z-40 flex w-[220px] flex-col gap-1 border-r border-line/50 bg-canvas px-3 py-4">
      <div className="mb-5 flex items-center gap-2.5 px-1">
        <img src={logo} alt="" data-opening-target className="h-8 w-8 rounded-lg" />
        <span className="display text-xl">Animes</span>
      </div>
      {NAV.map((n) => <Item key={n.to} {...n} />)}
      <p className="mb-1 mt-4 px-3 text-[10px] font-semibold uppercase tracking-widest text-muted">Minhas coisas</p>
      {MINE.map((n) => <Item key={n.to} {...n} />)}
    </nav>
  )
}

/** Barra de cima: voltar, avançar e a busca (Ctrl+K), sempre à mão. */
function TopBar() {
  const nav = useNavigate()
  const loc = useLocation()
  const input = useRef<HTMLInputElement>(null)
  const [text, setText] = useState('')
  const searching = loc.pathname === '/buscar'
  const q = new URLSearchParams(loc.search).get('q') ?? ''
  useEffect(() => { setText(searching ? q : '') }, [searching]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (!searching && !text) return
    const t = setTimeout(() => {
      const to = text.trim() ? `/buscar?q=${encodeURIComponent(text.trim())}` : '/buscar'
      if (text.trim() !== q || (!searching && text.trim())) nav(to, { replace: searching })
    }, 450)
    return () => clearTimeout(t)
  }, [text]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const key = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); input.current?.focus(); nav('/buscar') } }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  }, [nav])
  const arrow = 'rounded-full p-1.5 text-muted hover:bg-surface2 hover:text-fg'
  return (
    <header className="fixed left-[220px] right-0 top-0 z-30 flex h-14 items-center gap-2 bg-canvas/95 px-5">
      <button aria-label="Voltar" className={arrow} onClick={() => nav(-1)}><ChevronLeft size={20} /></button>
      <button aria-label="Avançar" className={arrow} onClick={() => nav(1)}><ChevronRight size={20} /></button>
      <label data-guide="buscar" className="mx-auto flex w-full max-w-md items-center gap-2.5 rounded-lg border border-line/60 bg-surface px-3 py-2 focus-within:border-fg/50">
        <SearchIcon size={15} className="text-muted" />
        <input ref={input} value={text} onChange={(e) => setText(e.target.value)} onFocus={() => { if (!searching) nav('/buscar') }}
          placeholder="Pesquisar animes" className="w-full bg-transparent text-[13px] outline-none" />
        <kbd className="shrink-0 rounded border border-line px-1.5 text-[10px] text-muted">Ctrl K</kbd>
      </label>
      <div className="w-16" />
    </header>
  )
}

/** Voltar (Esc, Alt+← e botão lateral do mouse): fecha o painel aberto; senão volta uma tela. */
function Keys() {
  const nav = useNavigate()
  const loc = useLocation()
  useEffect(() => {
    window.__nativeBack = () => {
      const top = backStack[backStack.length - 1]
      if (top) return top()
      if (loc.pathname !== '/') { nav(-1); return true }
      return false
    }
  }, [loc.pathname, nav])
  useEffect(() => { window.scrollTo(0, 0) }, [loc.pathname])
  return null
}

const wide = (page: ReactNode) => <div className="mx-auto max-w-6xl pb-10 pt-2">{page}</div>
/** Telas que vêm prontas do app de celular: numa coluna central. */
const column = (page: ReactNode) => <div className="mx-auto max-w-3xl pb-10 pt-2">{page}</div>

function Shell({ onReady }: { onReady: () => void }) {
  // a primeira tela já foi montada: a abertura pode sair
  useEffect(onReady, []) // eslint-disable-line react-hooks/exhaustive-deps
  const [settings] = useSettings()
  const loc = useLocation()
  useEffect(() => { applyTheme(settings) }, [settings.theme, settings.accent]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const mq = window.matchMedia?.('(prefers-color-scheme: light)')
    const on = () => applyTheme(getSettings())
    mq?.addEventListener('change', on)
    return () => mq?.removeEventListener('change', on)
  }, [])
  useEffect(() => { installDefaults(); checkUpdate() }, [])
  return (
    <div className="tv min-h-screen pl-[220px] pt-14">
      <Keys />
      <Sidebar />
      <TopBar />
      <UpdateBanner />
      <Routes>
        <Route path="/" element={<Home />} />
        <Route path="/anime/:id" element={<AnimePage key={loc.pathname} />} />
        <Route path="/buscar" element={<Search />} />
        <Route path="/lista" element={<MyList />} />
        <Route path="/historico" element={<History />} />
        <Route path="/titulo/:type/:id" element={column(<AddonTitle key={loc.pathname} />)} />
        <Route path="/explorar/:kind" element={wide(<Browse key={loc.pathname} />)} />
        <Route path="/addons" element={column(<Addons />)} />
        <Route path="/mais" element={column(<More />)} />
        <Route path="/guia" element={column(<Guide />)} />
      </Routes>
      <Onboarding />
    </div>
  )
}

export default function App({ onReady }: { onReady: () => void }) {
  return <HashRouter><Shell onReady={onReady} /><DesktopPlayer /></HashRouter>
}
