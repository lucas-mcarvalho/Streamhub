import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// O app roda de dentro do APK (assets do WebView): caminhos relativos e saída direto na pasta do projeto Android.
export default defineConfig({
  base: './',
  plugins: [react()],
  build: { outDir: '../android-filmes/app/src/main/assets/www', emptyOutDir: true, target: 'es2020', chunkSizeWarningLimit: 900 },
})
