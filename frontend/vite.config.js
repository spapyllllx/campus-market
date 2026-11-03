import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5173,
    open: false,
    // 默认只监听 IPv6 回环 [::1]，导致 http://127.0.0.1:5173 打不开（浏览器常走 IPv4）。
    // 这里同时监听 IPv4/IPv6，保证 localhost 与 127.0.0.1 都能访问。
    host: true,
    // 后端 Spring Boot 运行在 8081，统一前缀 /api
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8081',
        changeOrigin: true
      }
    }
  }
})
