import react from '@vitejs/plugin-react'
import { defineConfig, loadEnv } from 'vite'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'BACKEND_PROXY_')
  const backend = { target: env.BACKEND_PROXY_TARGET || 'http://localhost:8080', changeOrigin: true }
  const proxy = { '/api': backend, '/actuator': backend }

  return { plugins: [react()], server: { proxy }, preview: { proxy } }
})
