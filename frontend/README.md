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

## 지켜야 할 것

- 빌드에 넣는 환경 변수는 `VITE_KAKAO_JAVASCRIPT_KEY`뿐이에요. 다른 `VITE_` 변수가 있으면 빌드가 멈춰요 (frontend.md 7장). VAPID 공개키는 실행 중에 `GET /api/push/vapid-public-key`로 받아요.
- 상태를 바꾸는 요청은 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보내요 (`src/api/client.ts`, api.md 4.5).
- 개발 서버의 프록시는 `Host`를 바꾸지 않아요. 로그인 콜백 주소가 개발 서버 주소로 만들어져 쿠키가 같은 출처에 남아요. 실제 GitHub 로그인은 개발용 GitHub App이 있어야 해요 (H-02).
