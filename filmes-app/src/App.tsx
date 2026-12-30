import { isAndroid } from './lib/native'
import DesktopPlayer from './components/DesktopPlayer'
import { isDesktop } from './lib/native'
import { useEffect, useState } from 'react'
import { HashRouter, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router-dom'
import { Bookmark, Home as HomeIcon, Menu, Puzzle, Search as SearchIcon } from 'lucide-react'
import Home from './pages/Home'
import Search from './pages/Search'
import TitlePage from './pages/AddonTitle'
import MyList from './pages/MyList'
import Addons from './pages/Addons'
import More from './pages/More'
import Guide from './pages/Guide'
import Browse from './pages/Browse'
import Welcome from './components/Welcome'
import { RestoredNotice } from './components/Backup'
import { askPermission, autoBackup } from './lib/backup'
import { TabBeam, useOpened } from './components/motion'
import { backStack } from './components/ui'
import { installDefaults } from './lib/addons'
import { checkUpdate } from './lib/update'
import { applyTheme } from './lib/theme'
import { getSettings, useSettings } from './lib/store'

const TABS = [
  { to: '/', label: 'Início', icon: HomeIcon },
  { to: '/buscar', label: 'Buscar', icon: SearchIcon },
  { to: '/lista', label: 'Minha lista', icon: Bookmark },
  { to: '/addons', label: 'Addons', icon: Puzzle },
  { to: '/mais', label: 'Mais', icon: Menu },
]

/** Com o teclado aberto (a tela encolhe bastante), a barra de abas sai do caminho. */
function useKeyboardOpen() {
  const [open, setOpen] = useState(false)
  useEffect(() => {
    let full = window.innerHeight
    const on = () => { if (window.innerHeight > full) full = window.innerHeight; setOpen(window.innerHeight < full * 0.75) }
    const reset = () => { full = window.innerHeight; setOpen(false) }
    window.addEventListener('resize', on)
    window.addEventListener('orientationchange', reset)
    return () => { window.removeEventListener('resize', on); window.removeEventListener('orientationchange', reset) }
  }, [])
  return open
}

function TabBar() {
  const { pathname } = useLocation()
  const index = TABS.findIndex(tab => tab.to === pathname)
  if (useKeyboardOpen()) return null
  return (
    <nav className="safe-bottom fixed inset-x-0 bottom-0 z-40 border-t border-line/50 bg-canvas/95 backdrop-blur">
      <div className="mx-auto flex max-w-2xl">
        {isAndroid && <TabBeam index={index} count={TABS.length} />}
        {TABS.map(({ to, label, icon: Icon }) => (
          <NavLink key={to} to={to} end={to === '/'}
            className={({ isActive }) => `press flex flex-1 flex-col items-center gap-0.5 py-2 text-[10px] font-semibold ${isActive ? 'text-accent-400' : 'text-muted'}`}>
            {({ isActive }) => <><Icon size={22} strokeWidth={isActive ? 2.5 : 2} />{label}</>}
          </NavLink>
        ))}
      </div>
    </nav>
  )
}

/** Voltar do Android: fecha o painel aberto; senão volta uma tela; na tela inicial, sai do app. */
function BackHandler() {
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

function Shell({ onReady }: { onReady: () => void }) {
  // a primeira tela já foi montada: a abertura pode sair
  useEffect(onReady, []) // eslint-disable-line react-hooks/exhaustive-deps
  const [settings] = useSettings()
  useEffect(() => { applyTheme(settings) }, [settings.theme, settings.accent]) // eslint-disable-line react-hooks/exhaustive-deps
  // tema "Automático": acompanha a troca de claro/escuro do celular
  useEffect(() => {
    const mq = window.matchMedia?.('(prefers-color-scheme: light)')
    const on = () => applyTheme(getSettings())
    mq?.addEventListener('change', on)
    return () => mq?.removeEventListener('change', on)
  }, [])
  const loc = useLocation()
  const open = useOpened()
  const [first, setFirst] = useState(() => !localStorage.getItem('filmes.welcomed'))
  useEffect(() => { installDefaults(); checkUpdate() }, [])
  useEffect(() => {
    if (!isAndroid) return
    window.__backup = () => { autoBackup().catch(() => {}) }
    askPermission().catch(() => {})
  }, [])
  return (
    <div className="mx-auto min-h-dvh max-w-2xl pb-20">
      <BackHandler />
      <Routes>
        <Route path="/" element={<Home />} />
        <Route path="/buscar" element={<Search />} />
        <Route path="/explorar" element={<Browse key={loc.search} />} />
        <Route path="/titulo/:type/:id" element={<TitlePage key={loc.pathname} />} />
        <Route path="/lista" element={<MyList />} />
        <Route path="/addons" element={<Addons />} />
        <Route path="/mais" element={<More />} />
        <Route path="/guia" element={<Guide />} />
      </Routes>
      <TabBar />
      {open && <RestoredNotice />}
      {first && <Welcome onDone={() => { localStorage.setItem('filmes.welcomed', '1'); setFirst(false) }} />}
    </div>
  )
}

export default function App({ onReady }: { onReady: () => void }) {
  return <HashRouter><Shell onReady={onReady} />{isDesktop && <DesktopPlayer />}</HashRouter>
}
