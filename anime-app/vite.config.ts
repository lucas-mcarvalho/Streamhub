import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { mark } from './src/desktop/opening'
import { openingHtml } from '../shared/opening-page'

// O app roda de dentro do APK (assets do WebView): caminhos relativos e saída direto na pasta do projeto Android.
// "--mode desktop" (app Linux): mesma página, com a interface de computador (src/desktop/).
export default defineConfig(({ mode }) => ({
  base: './',
  plugins: [react(), mode === 'desktop' && {
    name: 'interface-desktop',
    transformIndexHtml: { order: 'pre' as const, handler: (html: string) => openingHtml(html.replace('/src/main.tsx', '/src/desktop/main.tsx'), { ...mark, character: '<img src="./nori-procura.webp" alt="" style="display:block;width:100%">' }) },
  }],
  server: { fs: { allow: ['..'] } },   // shared/ fica fora da pasta do app
  build: { outDir: '../android-anime/app/src/main/assets/www', emptyOutDir: true, target: 'es2020', chunkSizeWarningLimit: 900 },
}))
