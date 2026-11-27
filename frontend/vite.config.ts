import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the API runs separately on port 8080, and serves uploaded Event images itself; in
// Docker Compose nginx proxies /api and serves /images from the image volume.
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': 'http://localhost:8080',
      '/images': 'http://localhost:8080',
    },
  },
})
