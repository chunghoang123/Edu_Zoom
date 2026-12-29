import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// Proxy các lời gọi /api tới backend Spring Boot. Đổi đích bằng biến môi trường
// VITE_API_PROXY_TARGET (mặc định cổng 8080 của backend) hoặc đặt VITE_API_URL
// trong src/api/client.ts khi không dùng proxy.
const apiTarget = process.env.VITE_API_PROXY_TARGET ?? 'http://localhost:8080'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes('agora-rtc-sdk-ng')) {
            return 'agora-rtc'
          }
        },
      },
    },
  },
  server: {
    host: '0.0.0.0',
    port: 5173,
    allowedHosts: true,
    proxy: {
      '/api': {
        target: apiTarget,
        changeOrigin: true,
      },
      '/ws': {
        target: apiTarget,
        ws: true,
        changeOrigin: true,
      },
    },
  },
})
