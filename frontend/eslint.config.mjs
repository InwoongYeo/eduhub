// ESLint 설정 (D-51). 모든 워크스페이스를 frontend/에서 한 번에 검사한다: npm run lint
// 권장 규칙(JS·TypeScript·React Hooks)만 쓰고, 포맷은 검사하지 않는다(prettier 몫, D-39).
import js from '@eslint/js';
import reactHooks from 'eslint-plugin-react-hooks';
import globals from 'globals';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  {
    ignores: ['**/dist/**', '**/dist-web/**', '**/node_modules/**', 'packages/api-client/src/generated/**', '**/.__mf__temp/**', '**/.vite/**'],
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['**/*.{ts,tsx}'],
    plugins: { 'react-hooks': reactHooks },
    // 고전 규칙 두 개만 쓴다. v7 recommended의 React Compiler 규칙(set-state-in-effect, refs 등)은
    // React Compiler를 쓰지 않는 React 18 코드의 조회 훅 패턴 전체를 막으므로 켜지 않는다(D-51)
    rules: {
      'react-hooks/rules-of-hooks': 'error',
      'react-hooks/exhaustive-deps': 'warn',
    },
    languageOptions: { globals: globals.browser },
  },
  {
    files: ['**/*.{test,spec}.{ts,tsx}', '**/jest.setup.ts'],
    languageOptions: { globals: { ...globals.browser, ...globals.jest } },
  },
  {
    files: ['**/*.{cjs,mjs,js}', '**/vite.config.ts', 'packages/api-client/scripts/**'],
    languageOptions: { globals: globals.node },
    rules: { '@typescript-eslint/no-require-imports': 'off' },
  },
  // 한계: 정적 import만 검사한다. 동적 import()와 require()는 이 규칙이 보지 못한다.
  // 구조 규칙 (설계 docs/design/architecture-rules.md). 같은 규칙을 여러 블록에 쓰면 뒤 블록이 옵션을 통째로 덮어쓰므로
  // F2(앱 간 import 금지)를 앱별로 먼저 깔고, 화면 파일에는 F1(api 직접 import 금지)과 F2를 합쳐 다시 지정한다.
  ...['shell', 'course-mfe', 'enrollment-mfe'].flatMap((app) => {
    const others = ['shell', 'course-mfe', 'enrollment-mfe'].filter((o) => o !== app);
    // F2: 앱끼리 소스를 직접 import하지 않는다. shell의 MF 원격 이름(courseMfe/*, enrollmentMfe/*)은 경로가 아니라 허용된다.
    // 같은 앱 안에서 상위 폴더 이름이 다른 앱 이름과 같은 상대 경로(../shell/…)는 오탐할 수 있다. 그 폴더 이름을 바꾼다.
    const f2 = {
      group: others.flatMap((o) => [`**/apps/${o}`, `**/apps/${o}/**`, `../**/${o}`, `../**/${o}/**`, `@eduhub/${o}`, `@eduhub/${o}/**`]),
      message: `앱끼리 소스를 직접 import하지 않는다(${app}에서 ${others.join('·')} 금지). 공용 코드는 packages/에 둔다`,
    };
    const screenMessage = '화면은 hooks로만 데이터를 받는다(frontend/CLAUDE.md)';
    return [
      {
        files: [`apps/${app}/src/**/*.{ts,tsx}`],
        rules: { '@typescript-eslint/no-restricted-imports': ['error', { patterns: [f2] }] },
      },
      // F1: 화면(pages·components)은 api 모듈을 직접 import하지 않는다. 생성 클라이언트는 타입 import만 허용.
      // 테스트 파일은 api 모듈을 mock하므로 제외한다.
      {
        files: [`apps/${app}/src/pages/**/*.{ts,tsx}`, `apps/${app}/src/components/**/*.{ts,tsx}`],
        ignores: ['**/*.{test,spec}.{ts,tsx}'],
        rules: {
          '@typescript-eslint/no-restricted-imports': [
            'error',
            {
              patterns: [{ group: ['./api', './api/*', '../**/api', '../**/api/*'], message: screenMessage }, f2],
              paths: [{ name: '@eduhub/api-client', allowTypeImports: true, message: screenMessage }],
            },
          ],
        },
      },
    ];
  }),
);
