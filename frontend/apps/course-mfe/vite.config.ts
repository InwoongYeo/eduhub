import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { readFileSync } from 'node:fs';
import { federation } from '@module-federation/vite';

// 공유 모듈 버전은 이 앱 package.json의 dependencies에서 읽는다(없으면 requiredVersion 생략). strictVersion은 일부러 끈다(D-50)
const { dependencies } = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf8')) as {
  dependencies: Record<string, string>;
};
const shared = (name: string) => ({
  singleton: true,
  ...(dependencies[name] ? { requiredVersion: dependencies[name] } : {}),
});

// 단독 실행(포트 3001)이면서 shell에 원격 모듈로 노출된다 (D-50). /api 요청은 개발 서버 프록시로 백엔드(8080)에 넘긴다 (D-25: CORS 설정 대신 프록시)
// 백엔드를 다른 포트로 띄웠다면 셸 환경 변수 EDUHUB_API_TARGET(예: http://localhost:9080)으로 바꾼다. 루트 .env는 읽지 않는다 (Windows 예약 포트 대비, D-47)
// 운영 빌드의 배포 경로는 셸 환경 변수 EDUHUB_COURSE_BASE(예: /mfe/course/)로 정한다. 앱마다 이름이 달라 같은 셸에서 다른 앱을 빌드해도 섞이지 않는다
export default defineConfig({
  base: process.env.EDUHUB_COURSE_BASE ?? '/',
  plugins: [
    react(),
    federation({
      name: 'courseMfe',
      filename: 'remoteEntry.js',
      exposes: {
        './CourseCatalog': './src/pages/CourseListPage.tsx',
        './CourseAdmin': './src/pages/AdminCoursePage.tsx',
        './UserAdmin': './src/pages/AdminUserPage.tsx',
      },
      dts: false, // 원격 타입은 shell의 src/remotes.d.ts에 직접 선언한다
      shared: {
        react: shared('react'),
        'react/jsx-runtime': shared('react'),
        'react-dom': shared('react-dom'),
        '@mui/material': shared('@mui/material'),
        '@emotion/react': shared('@emotion/react'),
        '@emotion/styled': shared('@emotion/styled'),
        '@eduhub/common': shared('@eduhub/common'),
      },
    }),
  ],
  build: { target: 'esnext' },
  server: {
    port: 3001,
    proxy: {
      '/api': process.env.EDUHUB_API_TARGET || 'http://localhost:8080',
    },
  },
});
