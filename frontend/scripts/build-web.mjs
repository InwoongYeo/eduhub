// 웹 정적 산출물 빌드 (D-56).
// shell·course-mfe·enrollment-mfe를 운영 경로 기준으로 빌드해 frontend/dist-web/ 한 폴더로 합친다.
//   dist-web/            <- apps/shell/dist
//   dist-web/mfe/course/ <- apps/course-mfe/dist
//   dist-web/mfe/enrollment/ <- apps/enrollment-mfe/dist
//   dist-web/version.txt <- 버전
// 사용법 (frontend/에서): npm run build:web -- web-<12 hex>   (인자 없으면 'local')
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const frontendDir = join(dirname(fileURLToPath(import.meta.url)), '..');
const distWeb = join(frontendDir, 'dist-web');

const version = process.argv[2] ?? 'local';
if (version !== 'local' && !/^web-[0-9a-f]{12}$/.test(version)) {
  console.error(`버전 형식 오류: ${version} (local 또는 web-<12 hex>)`);
  process.exit(1);
}

const env = {
  ...process.env,
  EDUHUB_COURSE_BASE: '/mfe/course/',
  EDUHUB_ENROLLMENT_BASE: '/mfe/enrollment/',
  EDUHUB_COURSE_REMOTE: '/mfe/course/remoteEntry.js',
  EDUHUB_ENROLLMENT_REMOTE: '/mfe/enrollment/remoteEntry.js',
};

for (const app of ['course-mfe', 'enrollment-mfe', 'shell']) {
  const result = spawnSync(`npm run build -w apps/${app}`, {
    cwd: frontendDir,
    env,
    shell: true,
    stdio: 'inherit',
  });
  if (result.status !== 0) {
    console.error(`${app} 빌드 실패`);
    process.exit(result.status ?? 1);
  }
}

rmSync(distWeb, { recursive: true, force: true });
mkdirSync(distWeb, { recursive: true });
cpSync(join(frontendDir, 'apps/shell/dist'), distWeb, { recursive: true });
cpSync(join(frontendDir, 'apps/course-mfe/dist'), join(distWeb, 'mfe/course'), { recursive: true });
cpSync(join(frontendDir, 'apps/enrollment-mfe/dist'), join(distWeb, 'mfe/enrollment'), { recursive: true });
writeFileSync(join(distWeb, 'version.txt'), version);

for (const required of ['index.html', 'version.txt', 'mfe/course/remoteEntry.js', 'mfe/enrollment/remoteEntry.js']) {
  if (!existsSync(join(distWeb, required))) {
    console.error(`필수 산출물 없음: dist-web/${required}`);
    process.exit(1);
  }
}
console.log(`dist-web 생성 완료 (${version})`);
