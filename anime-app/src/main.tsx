import { isAndroid } from './lib/native'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import './index.css'
import { applyTheme } from './lib/theme'
import { getSettings } from './lib/store'

if (isAndroid) {
  const style = document.createElement('link')
  style.rel = 'stylesheet'
  style.href = '../lume/mobile.css'
  document.head.appendChild(style)
}
applyTheme(getSettings())
createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>)
