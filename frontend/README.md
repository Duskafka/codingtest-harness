# studybot 프론트엔드

React + TypeScript + Vite 정적 빌드예요 (S16, OD-10). 운영에서는 Nginx가 `/`에서 이 빌드를 주고, API 경로는 Spring으로 넘겨요 (architecture.md 4.1, S17).

## 준비

- Node 22 (`.nvmrc`). 버전은 `package.json`에 정확히 고정했고 `package-lock.json`으로 설치해요.

```bash
cd frontend
npm ci
```

## 명령

| 명령 | 하는 일 |
|---|---|
| `npm run dev` | 개발 서버. `/api`, `/oauth2`, `/login/oauth2`, `/logout`, `/github/setup`은 `http://localhost:8080`(또는 `STUDYBOT_BACKEND_URL`)으로 넘겨요 |
| `npm run lint` | ESLint (`dangerouslySetInnerHTML` 금지 포함) |
| `npm run typecheck` | 타입 검사 |
| `npm test` | 화면·클라이언트 테스트 (Vitest + Testing Library, 가짜 API) |
| `npm run build` | 타입 검사 → 빌드 → `scripts/check-dist.mjs`(정적 파일 이름의 해시 확인) |

모든 명령은 먼저 `npm run gen:api`로 `openapi.json`에서 API 타입(`src/api/schema.d.ts`, 커밋하지 않음)을 만들어요.

## API 타입의 원본 (`openapi.json`)

백엔드 springdoc 명세를 커밋한 파일이에요. 운영에서는 명세 엔드포인트를 꺼 두니 테스트 컨텍스트에서 만들어요. 백엔드 테스트(`OpenApiIntegrationTest`)가 지금 명세와 비교해서, 백엔드 API를 바꾸고 이 파일을 갱신하지 않으면 `./gradlew build`가 실패해요. 갱신은 레포 루트에서 이렇게 해요.

```bash
./gradlew test --tests 'com.duskafka.studybot.OpenApiIntegrationTest' -PupdateOpenApi=true
```

## PWA (서비스 워커·매니페스트·아이콘)

`public/` 아래 파일은 Vite가 이름을 바꾸지 않고 `dist/` 맨 위에 그대로 복사해요. 고정 주소라 Nginx가 캐시하지 않게(`no-cache`) 줘요 (`deploy/web/nginx/default.conf`).

| 파일 | 하는 일 |
|---|---|
| `public/sw.js` | 서비스 워커. `push`로 알림을 띄우고, 알림을 누르면 payload의 `url`(같은 출처 경로만)을 열어요. `fetch` 리스너와 캐시는 없어요 (오프라인 캐시는 하지 않음, S16). 맨 위 `// @ts-check`와 `tsconfig.sw.json`으로 `npm run typecheck`가 타입을 검사해요 |
| `public/manifest.webmanifest` | 홈 화면에 추가할 때 쓰는 이름·색·아이콘 |
| `public/icons/` | `icon.svg`가 원본이에요. PNG는 `node scripts/make-icons.mjs`로 다시 만들어요. Playwright 모듈과 Chromium이 필요해요. npm 의존성에는 넣지 않았어요. 없으면 `npm install --no-save playwright`(모듈)과 `npx playwright install chromium`(브라우저)으로 받아요 |

- 서비스 워커는 앱이 시작할 때 `/sw.js`를 범위 `/`, `updateViaCache: 'none'`으로 등록해요(`src/push/pushDevice.ts`). 알림 권한은 첫 방문에 묻지 않고, 가입 완료·스터디 만든 직후의 '알림 받기' 버튼이나 알림 설정(`/notifications`)에서 누를 때만 물어요.
- 이 기기의 구독 id는 localStorage `studybot.pushSubscription`에 사용자 id와 함께 둬요(저장소가 막히면 이번 방문 동안만 메모리에). 로그아웃하면 먼저 서버에서 이 구독을 지워요. 지우는 요청(`DELETE`)만 2초까지 기다리고 끊어요. 알림을 등록하는 동안에는 로그아웃 버튼이, 로그아웃하는 동안에는 알림 받기·알림 허용 버튼이 꺼져요.
- 앞사람이 로그아웃하지 않은 브라우저에 다른 사람이 로그인하면, 기억해 둔 사용자 id가 달라서 브라우저 구독을 해제해요(`forgetPreviousUser`). 한 탭의 로그아웃은 `src/auth/signOutChannel.ts`가 다른 탭에 알리고, 탭으로 돌아올 때마다 `GET /api/me`를 다시 불러 사용자가 바뀌었으면 캐시를 비우고 화면을 새로 만들어요(`useMe`, `RootLayout`).
- `public/`에 파일을 더하면 `scripts/check-dist.mjs`의 `UNHASHED_ALLOWED`에도 더해야 빌드가 통과해요. 목록의 파일이 빌드 결과에 없어도 빌드가 멈춰요.
- 브라우저로 알림을 확인할 때 Playwright 기본 헤드리스(headless shell)는 알림 권한이 늘 `denied`라서 `chromium.launch({ channel: 'chromium' })`으로 띄워요. 헤드리스에는 푸시 서비스가 없어서 구독은 가짜로 바꾸고, 실제 `push` 이벤트는 CDP `ServiceWorker.deliverPushMessage`로 보낼 수 있어요.

## 카카오톡 공유

오늘 현황(화면 6)에서 그룹 스터디의 방장에게 '카카오톡으로 공유'와 '공유 문구 복사'가 보여요 (5.9). 카카오톡 공유는 공유 카드(`GET /api/studies/{id}/share-card?type=today`)의 제목·요약을 텍스트 템플릿으로 보내고, '현황 보기' 버튼이 오늘 현황 주소를 열어요 (`src/share/kakao.ts`).

- 키는 빌드 환경 변수 `VITE_KAKAO_JAVASCRIPT_KEY`예요. 카카오 앱의 **JavaScript 키**만 넣어요. Admin 키·REST API 키는 비밀이라 넣지 않아요. 키가 없으면 카카오톡 버튼이 숨고 복사만 보여요.
    - 운영: 저장소 변수(Settings → Secrets and variables → Actions → **Variables**) `KAKAO_JAVASCRIPT_KEY`를 CI `image` 잡이 web 이미지 빌드 인자로 넘겨요 (H-06). 비밀(Secrets)이 아니에요.
        - 키는 이미지를 만들 때 들어가요. 변수를 등록해도 CI가 돌지 않고, 이미 배포한 이미지는 바뀌지 않아요. 변수를 등록한 뒤 master에 병합되는 다음 PR의 이미지부터 키가 들어가요. 그 이미지가 배포된 뒤(배포 타이머가 `prod` 태그를 따라감, infra.md 9.2) 공유를 확인해요.
    - 개발: 운영 도메인만 등록한 운영 앱 대신 개발용 카카오 앱을 따로 만들고(5.9), 그 키를 `frontend/.env.local`(커밋하지 않음)에 `VITE_KAKAO_JAVASCRIPT_KEY=…`로 둬요. 테스트(`npm test`)는 이 키를 읽지 않아요(`vite.config.ts`의 `test.env`). 키가 필요한 테스트는 `vi.stubEnv`로 넣어요.
        - JavaScript SDK 도메인에는 화면을 여는 주소(`http://localhost:5173`)를 등록해요.
        - 웹 도메인에는 공유 카드 링크의 도메인을 등록해요. 링크는 백엔드가 `STUDYBOT_PUBLIC_BASE_URL`(경로 없는 https 주소, H-10)로 만들어서 `localhost:5173`이 아니에요. 개발 백엔드에 넣은 https 주소를 등록해야 '현황 보기' 링크가 동작해요.
- 카카오 앱 설정(H-06): 앱 → 플랫폼 키 → JavaScript 키 → **JavaScript SDK 도메인**과, 제품 링크 관리 → **웹 도메인**에 운영 도메인을 등록해요. 웹 도메인에 없으면 '현황 보기' 링크가 막혀요. 메뉴 이름은 콘솔을 직접 보고 적은 것이 아니라 지금 콘솔과 다를 수 있어요.
- SDK는 공유 칸이 보일 때만 `https://t1.kakaocdn.net/kakao_js_sdk/<버전>/kakao.min.js`를 SRI 값과 함께 넣어요. 버전을 올릴 때는 [다운로드 페이지](https://developers.kakao.com/docs/latest/ko/javascript/download)의 SRI 해시로 `src/share/kakao.ts`의 두 값을 함께 바꿔요. 값이 다르면 브라우저가 실행하지 않아 카카오톡 버튼이 꺼져요.
- PC에서는 SDK가 누른 그 자리에서 팝업을 열어야 막히지 않아요. 그래서 공유 카드를 미리 받아 두고, 누르면 기다리지 않고 보내요.
    - 카드는 화면을 보는 동안 1분마다, 면제권을 쓰거나 취소한 뒤 다시 받아요. 받은 지 2분이 넘은 카드(탭이 뒤에 있었거나 기기가 잠들었던 뒤)는 보내지 않고 새로 받아요.
- CSP(`deploy/web/nginx/security-headers.conf`)는 카카오 SDK가 쓰는 주소 셋을 열어요: `script-src` `https://t1.kakaocdn.net/kakao_js_sdk/`(SDK 폴더만), `connect-src` `https://kapi.kakao.com`(휴대폰에서 템플릿 확인), `form-action` `https://sharer.kakao.com`(PC 공유 팝업).
    - PC에서 SDK가 숨긴 폼에 붙이는 `style` 속성은 `style-src 'self'`에 막혀 콘솔에 CSP 위반이 하나 찍혀요. 숨은 입력만 있는 폼을 보내고 바로 지워서 공유에는 영향이 없어요.

## 지켜야 할 것

- 빌드에 넣는 환경 변수는 `VITE_KAKAO_JAVASCRIPT_KEY`뿐이에요. 다른 `VITE_` 변수가 있으면 빌드가 멈춰요 (frontend.md 7장). VAPID 공개키는 실행 중에 `GET /api/push/vapid-public-key`로 받아요.
- `npm run build`의 `scripts/check-dist.mjs`는 빌드 결과물에서 비밀값 모양(개인키, GitHub 토큰, AWS 액세스 키, 디스코드 웹훅 주소)을 찾으면 빌드를 멈춰요.
- 상태를 바꾸는 요청은 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보내요 (`src/api/client.ts`, api.md 4.5).
- 개발 서버의 프록시는 `Host`를 바꾸지 않아요. 로그인 콜백 주소가 개발 서버 주소로 만들어져 쿠키가 같은 출처에 남아요. 실제 GitHub 로그인은 개발용 GitHub App이 있어야 해요 (H-02).
