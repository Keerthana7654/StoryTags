import react from '@vitejs/plugin-react'
import { VitePWA } from 'vite-plugin-pwa'
import { defineConfig } from 'vitest/config'
import en from './src/i18n/en.json'

export default defineConfig({
  server: { proxy: { '/api/v1': 'http://127.0.0.1:8080' } },
  plugins: [
    react(),
    VitePWA({
      manifest: {
        name: en.appName,
        short_name: en.appName,
        start_url: '/',
        display: 'standalone',
      },
      workbox: {
        navigateFallbackDenylist: [/^\/api\//],
      },
    }),
  ],
  test: {
    include: ['src/**/*.test.{ts,tsx}'],
  },
})
