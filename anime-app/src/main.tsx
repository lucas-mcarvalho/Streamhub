import { isAndroid } from './lib/native'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import '../../shared/motion.css'
import './index.css'
import { installMotion } from '../../shared/motion'
import { installFlights } from '../../shared/flight'
import { loading, screenReady } from '../../shared/opening'
import { applyTheme } from './lib/theme'
import { getSettings } from './lib/store'

let styles: Promise<unknown> | undefined
if (isAndroid) {
  const style = document.createElement('link')
  style.rel = 'stylesheet'
  style.href = '../comum/mobile.css'
  styles = new Promise((r) => { style.onload = style.onerror = r })
  document.head.appendChild(style)
}
loading('Preparando a tela inicial')
installMotion()
installFlights()
applyTheme(getSettings())
createRoot(document.getElementById('root')!).render(<StrictMode><App onReady={() => screenReady(styles)} /></StrictMode>)
