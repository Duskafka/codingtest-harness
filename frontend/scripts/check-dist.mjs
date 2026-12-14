// 빌드 결과물 검사 (S16 수용 기준 '정적 파일 이름에는 해시가 붙는다', frontend.md 7장).
// index.html은 늘 네트워크에서 받고(캐시 헤더는 Nginx, S17), 그 밖의 정적 파일은 이름에 해시가 있어 오래 캐시해도 된다.
// 해시 없이 둘 수 있는 파일은 아래 목록뿐이다. 모두 주소가 바뀌면 안 되는 파일이고, Nginx가 no-cache로 준다(/assets/ 밖).
// - sw.js: 서비스 워커는 같은 주소여야 새 버전으로 바뀐다 (S16 만들 것 3, 수용 기준 'sw.js와 index.html은 캐시하지 않고')
// - manifest.webmanifest, icons/: 홈 화면에 추가한 앱이 기억하는 주소 (index.html·매니페스트가 가리킴)
import { readdirSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

// URL의 pathname은 공백·한글을 퍼센트 인코딩하므로 파일 경로로 바꿔 쓴다
const DIST = fileURLToPath(new URL('../dist/', import.meta.url));
const UNHASHED_ALLOWED = new Set([
  'index.html',
  'sw.js',
  'manifest.webmanifest',
  'icons/icon.svg',
  'icons/icon-192.png',
  'icons/icon-512.png',
  'icons/icon-maskable-512.png',
  'icons/apple-touch-icon.png',
]);
const HASHED = /-[A-Za-z0-9_-]{8,}\.[a-z0-9]+$/;

function walk(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? walk(path) : [relative(DIST, path)];
  });
}

const files = walk(DIST);
const problems = files.filter((file) => !UNHASHED_ALLOWED.has(file) && !HASHED.test(file));
if (problems.length > 0) {
  console.error('이름에 해시가 없는 정적 파일이 있어요 (캐시하면 옛 화면이 떠요, frontend.md 7장):');
  for (const file of problems) console.error(`  ${file}`);
  process.exit(1);
}
// 허용 목록의 파일은 index.html·매니페스트·서비스 워커 등록이 고정 주소로 가리킨다. 빠지면 홈 화면 앱·알림이 깨진다
const missing = [...UNHASHED_ALLOWED].filter((file) => !files.includes(file));
if (missing.length > 0) {
  console.error('빌드 결과물에 있어야 할 고정 주소 파일이 없어요 (public/):');
  for (const file of missing) console.error(`  ${file}`);
  process.exit(1);
}
console.log('check-dist: 고정 주소 파일(index.html, sw.js, 매니페스트, 아이콘) 밖의 정적 파일 이름에 모두 해시가 있어요.');
