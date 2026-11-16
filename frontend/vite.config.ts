import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the API runs separately on port 8080; in Docker Compose nginx proxies /api.
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
