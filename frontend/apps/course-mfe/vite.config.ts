import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// 단독 실행(포트 3001). /api 요청은 개발 서버 프록시로 백엔드(8080)에 넘긴다 (D-25: CORS 설정 대신 프록시)
// 백엔드를 다른 포트로 띄웠다면 셸 환경 변수 EDUHUB_API_TARGET(예: http://localhost:9080)으로 바꾼다. 루트 .env는 읽지 않는다 (Windows 예약 포트 대비, D-47)
export default defineConfig({
  plugins: [react()],
  server: {
    port: 3001,
    proxy: {
      '/api': process.env.EDUHUB_API_TARGET || 'http://localhost:8080',
    },
  },
});
