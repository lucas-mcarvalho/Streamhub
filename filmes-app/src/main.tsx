import { isAndroid } from './lib/native'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import '../../shared/motion.css'
import './index.css'
import { installMotion } from '../../shared/motion'
import { installFlights } from '../../shared/flight'
import { applyTheme } from './lib/theme'
import { getSettings } from './lib/store'

if (isAndroid) {
  const style = document.createElement('link')
  style.rel = 'stylesheet'
  style.href = '../comum/mobile.css'
  document.head.appendChild(style)
}
installMotion()
installFlights()
applyTheme(getSettings())
createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>)
