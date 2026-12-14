// PWA 아이콘 PNG 만들기 (S16 만들 것 3). public/icons/icon.svg를 원본으로 그려 PNG로 저장한다.
// 손으로 돌릴 때만 쓴다(빌드·CI는 부르지 않음). 원본을 바꾸면 이 스크립트를 돌려 PNG를 함께 커밋한다.
// Playwright 모듈과 Chromium이 있어야 한다. npm 의존성에는 넣지 않았다(클라우드 세션에는 둘 다 미리 깔려 있다).
// 없으면 frontend/에서 두 단계로 받는다. npx playwright install만으로는 아래 require('playwright')가 찾을 모듈이 생기지 않는다.
//   npm install --no-save playwright   (모듈. package.json·package-lock.json은 바꾸지 않는다)
//   npx playwright install chromium    (브라우저)
//   node scripts/make-icons.mjs
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const ICONS = fileURLToPath(new URL('../public/icons/', import.meta.url));
const rounded = readFileSync(`${ICONS}icon.svg`, 'utf8');
// 마스크 아이콘(안드로이드)과 애플 터치 아이콘은 기기가 모양을 깎으니 모서리 없이 꽉 채운다. 체크 표시는 가운데 안전 영역(지름 80%) 안에 있다
const fullBleed = rounded.replace(/ rx="\d+"/, '');

const outputs = [
  { file: 'icon-192.png', size: 192, svg: rounded },
  { file: 'icon-512.png', size: 512, svg: rounded },
  { file: 'icon-maskable-512.png', size: 512, svg: fullBleed },
  { file: 'apple-touch-icon.png', size: 180, svg: fullBleed },
];

const browser = await chromium.launch();
try {
  for (const { file, size, svg } of outputs) {
    const page = await browser.newPage({ viewport: { width: size, height: size }, deviceScaleFactor: 1 });
    const html = `<!doctype html><style>html,body{margin:0;background:transparent}svg{display:block;width:${size}px;height:${size}px}</style>${svg}`;
    await page.setContent(html);
    await page.screenshot({ path: `${ICONS}${file}`, omitBackground: true });
    await page.close();
    console.log(`make-icons: ${file} (${size}×${size})`);
  }
} finally {
  await browser.close();
}
