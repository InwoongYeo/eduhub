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

// shell(포트 3000). 원격 앱(course-mfe, enrollment-mfe)을 Module Federation으로 불러온다 (D-50)
// 원격 주소와 백엔드 주소는 셸 환경 변수 EDUHUB_COURSE_REMOTE, EDUHUB_ENROLLMENT_REMOTE, EDUHUB_API_TARGET으로 바꾼다 (루트 .env는 읽지 않음, D-47)
export default defineConfig({
  // shell은 운영에서도 출처 루트('/')에 둔다(D-50). 원격의 배포 경로 변수는 읽지 않는다
  base: '/',
  plugins: [
    react(),
    federation({
      name: 'shell',
      remotes: {
        courseMfe: {
          type: 'module',
          name: 'courseMfe',
          entry: process.env.EDUHUB_COURSE_REMOTE ?? 'http://localhost:3001/remoteEntry.js',
        },
        enrollmentMfe: {
          type: 'module',
          name: 'enrollmentMfe',
          entry: process.env.EDUHUB_ENROLLMENT_REMOTE ?? 'http://localhost:3002/remoteEntry.js',
        },
      },
      // loaded-first: 시작 때 모든 원격의 remoteEntry를 받지 않고, 경로를 열 때 해당 원격만 받는다(원격 장애 격리)
      shareStrategy: 'loaded-first',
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
    port: 3000,
    proxy: {
      '/api': process.env.EDUHUB_API_TARGET || 'http://localhost:8080',
    },
  },
});
