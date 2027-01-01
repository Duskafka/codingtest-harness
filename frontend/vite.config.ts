import react from '@vitejs/plugin-react';
import { readFileSync } from 'node:fs';
import { loadEnv, type Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

/**
 * 빌드 결과물에 들어가도 되는 환경 변수. 프론트에 넣는 값은 VAPID 공개키와 카카오 JavaScript 키뿐이다
 * (frontend.md 7장, S16 수용 기준). VAPID 공개키는 실행 중에 GET /api/push/vapid-public-key로 받으니 여기 없다.
 * Vite는 VITE_로 시작하는 변수만 클라이언트 코드에 넣으므로, 그 이름을 이 목록으로 막는다.
 */
const ALLOWED_CLIENT_ENV = new Set(['VITE_KAKAO_JAVASCRIPT_KEY']);

/**
 * Spring 앱으로 넘기는 경로 (architecture.md 4.1). 개발 서버만 쓴다. 운영은 Nginx가 같은 경로를 넘긴다 (S17).
 * /admin 아래는 화면(/admin/ops)이 부르는 API만 적는다 (S24).
 */
const BACKEND_PATHS = [
  '/api',
  '/oauth2',
  '/login/oauth2',
  '/logout',
  '/github/setup',
  '/admin/metrics',
  '/admin/notifications',
];

/** 함께 배포하는 글꼴 (SIL Open Font License). 라이선스가 글꼴과 함께 전문을 넣으라고 해서 결과물에 같이 둔다. */
const FONTS = ['gowun-dodum', 'ibm-plex-sans-kr'];

function fontLicenses(): Plugin {
  return {
    name: 'font-licenses',
    apply: 'build',
    generateBundle() {
      for (const font of FONTS) {
        const source = readFileSync(new URL(`node_modules/@fontsource/${font}/LICENSE`, import.meta.url), 'utf8');
        this.emitFile({ type: 'asset', name: `${font}-license.txt`, source });
      }
    },
  };
}

export default defineConfig(({ mode }) => {
  const unknown = Object.keys(loadEnv(mode, process.cwd(), 'VITE_')).filter((name) => !ALLOWED_CLIENT_ENV.has(name));
  if (unknown.length > 0) {
    throw new Error(
      `빌드에 넣을 수 없는 환경 변수예요: ${unknown.join(', ')}. 프론트에는 비밀값을 두지 않아요 (frontend.md 7장).`,
    );
  }
  const backend = process.env.STUDYBOT_BACKEND_URL ?? 'http://localhost:8080';
  return {
    plugins: [react(), fontLicenses()],
    build: {
      // 작은 글꼴 조각을 CSS에 data:로 넣지 않는다. 운영 CSP의 font-src가 'self'라 막힌다 (9.7). 나머지는 기본값(4KB)을 따른다
      assetsInlineLimit: (file) => (file.endsWith('.woff2') ? false : undefined),
    },
    server: {
      proxy: Object.fromEntries(BACKEND_PATHS.map((path) => [path, { target: backend }])),
    },
    test: {
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      restoreMocks: true,
      unstubGlobals: true,
      unstubEnvs: true,
      // 테스트는 개발자의 frontend/.env.local에 둔 카카오 키를 읽지 않는다. 키가 필요한 테스트는 vi.stubEnv로 넣는다
      env: { TZ: 'Asia/Seoul', VITE_KAKAO_JAVASCRIPT_KEY: '' },
    },
  };
});
