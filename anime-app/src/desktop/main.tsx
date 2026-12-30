import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import '@fontsource/roboto/400.css'
import '@fontsource/roboto/500.css'
import '@fontsource/roboto/700.css'
import '../../../shared/motion.css'
import '../index.css'
import './desktop.css'
import { installMotion } from '../../../shared/motion'
import { installFlights } from '../../../shared/flight'
import { enableDragScroll } from './dragScroll'
import { loading, screenReady } from '../../../shared/opening'
import { applyTheme } from '../lib/theme'
import { getSettings } from '../lib/store'

// Interface do computador: o mesmo desenho do StreamHub TV (menu lateral, arte do título ao fundo e fileiras), com
// mouse e teclado. Catálogo, fontes, addons e player são os do app de celular.
loading('Preparando a tela inicial')
installMotion()
installFlights()
applyTheme(getSettings())
enableDragScroll()
createRoot(document.getElementById('root')!).render(<StrictMode><App onReady={() => screenReady()} /></StrictMode>)
