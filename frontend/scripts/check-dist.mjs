// 빌드 결과물 검사 (S16 수용 기준 '정적 파일 이름에는 해시가 붙는다', frontend.md 7장).
// index.html은 늘 네트워크에서 받고(캐시 헤더는 Nginx, S17), 그 밖의 정적 파일은 이름에 해시가 있어 오래 캐시해도 된다.
// 해시 없이 둘 수 있는 파일은 아래 목록뿐이다. PWA PR에서 sw.js·매니페스트·아이콘을 더한다.
import { readdirSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

// URL의 pathname은 공백·한글을 퍼센트 인코딩하므로 파일 경로로 바꿔 쓴다
const DIST = fileURLToPath(new URL('../dist/', import.meta.url));
const UNHASHED_ALLOWED = new Set(['index.html']);
const HASHED = /-[A-Za-z0-9_-]{8,}\.[a-z0-9]+$/;

function walk(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? walk(path) : [relative(DIST, path)];
  });
}

const problems = walk(DIST).filter((file) => !UNHASHED_ALLOWED.has(file) && !HASHED.test(file));
if (problems.length > 0) {
  console.error('이름에 해시가 없는 정적 파일이 있어요 (캐시하면 옛 화면이 떠요, frontend.md 7장):');
  for (const file of problems) console.error(`  ${file}`);
  process.exit(1);
}
console.log('check-dist: 정적 파일 이름에 모두 해시가 있어요.');
