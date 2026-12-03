// OpenAPI 문서(openapi.json)로 Axios 클라이언트(src/generated)를 생성한다 (D-53).
// 사용: frontend/에서 npm run generate:api (또는 이 패키지 안에서 npm run generate:api)
//
// openapi-generator-cli는 설정 파일(openapitools.json)을 process.env.PWD → INIT_CWD → cwd 순서로 찾는다.
// 워크스페이스 스크립트로 실행하면 이 값이 frontend/ 루트라 이 패키지의 설정(버전 고정·jar 저장 위치)을 못 찾고
// 최신 버전으로 새 설정을 만든다. 그래서 작업 폴더를 이 패키지로 맞춰 실행한다.
import { spawnSync } from 'node:child_process';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const packageDir = fileURLToPath(new URL('..', import.meta.url));
const cli = createRequire(import.meta.url).resolve('@openapitools/openapi-generator-cli/main.js');

const result = spawnSync(
  process.execPath,
  [
    cli,
    'generate',
    '-i', 'openapi.json',
    '-g', 'typescript-axios',
    '-o', 'src/generated',
    '--additional-properties=supportsES6=true',
  ],
  {
    cwd: packageDir,
    env: { ...process.env, PWD: packageDir, INIT_CWD: packageDir },
    stdio: 'inherit',
  },
);
process.exit(result.status ?? 1);
