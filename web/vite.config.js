import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/collab': {
        target: process.env.VITE_COLLAB_TARGET || 'ws://localhost:1234',
        ws: true,
        rewrite: (path) => path.replace(/^\/collab/, '')
      },
      '/api': process.env.VITE_API_TARGET || 'http://localhost:8080'
    }
  }
})
