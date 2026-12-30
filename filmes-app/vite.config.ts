import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// O app roda de dentro do APK (assets do WebView): caminhos relativos e saída direto na pasta do projeto Android.
// "--mode desktop" (app Linux): mesma página, com a interface de computador (src/desktop/, desenho do app de TV).
export default defineConfig(({ mode }) => ({
  base: './',
  plugins: [react(), mode === 'desktop' && {
    name: 'interface-desktop',
    transformIndexHtml: { order: 'pre' as const, handler: (html: string) => html.replace('/src/main.tsx', '/src/desktop/main.tsx') },
  }],
  server: { fs: { allow: ['..'] } },   // shared/ fica fora da pasta do app
  build: { outDir: '../android-filmes/app/src/main/assets/www', emptyOutDir: true, target: 'es2020', chunkSizeWarningLimit: 900 },
}))
