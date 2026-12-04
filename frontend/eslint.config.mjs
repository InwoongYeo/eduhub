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
);
