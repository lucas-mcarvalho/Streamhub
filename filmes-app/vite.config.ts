import { readFileSync } from 'node:fs'
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { Breu } from './src/components/Breu'
import { mark } from './src/desktop/opening'
import { openingHtml } from '../shared/opening-page'

// O app roda de dentro do APK (assets do WebView): caminhos relativos e saída direto na pasta do projeto Android.
// "--mode desktop" (app Linux): mesma página, com a interface de computador (src/desktop/, desenho do app de TV).
export default defineConfig(({ mode }) => ({
  base: './',
  plugins: [react(), mode === 'desktop' && {
    name: 'interface-desktop',
    transformIndexHtml: { order: 'pre' as const, handler: (html: string) => openingHtml(html.replace('/src/main.tsx', '/src/desktop/main.tsx'), { ...mark, character: renderToStaticMarkup(createElement(Breu, { mood: 'foco' })).replaceAll('rgb(var(--accent))', 'rgb(var(--o))') }) },
  }, mode === 'desktop' && {
    // renderizador das legendas ASS (libass), o mesmo da web; só o player do computador usa, então não vai no APK
    name: 'jassub',
    generateBundle() {
      for (const f of ['jassub-worker.js', 'jassub-worker.wasm', 'jassub-worker-modern.wasm', 'default.woff2', 'COPYRIGHT'])
        (this as unknown as { emitFile(o: object): void }).emitFile({ type: 'asset', fileName: 'jassub/' + f, source: readFileSync('node_modules/jassub/dist/' + f) })
    },
  }],
  server: { fs: { allow: ['..'] } },   // shared/ fica fora da pasta do app
  build: { outDir: '../android-filmes/app/src/main/assets/www', emptyOutDir: true, target: 'es2020', chunkSizeWarningLimit: 900 },
}))
