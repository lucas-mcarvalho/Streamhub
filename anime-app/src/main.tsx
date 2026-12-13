import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import './index.css'
import { applyTheme } from './lib/theme'
import { getSettings } from './lib/store'

applyTheme(getSettings())
createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>)
