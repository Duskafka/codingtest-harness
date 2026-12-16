/** 빌드에 넣는 환경 변수 (vite.config.ts 허용 목록). 카카오 JavaScript 키는 공개 값이고 등록한 도메인에서만 동작한다 (5.9, frontend.md 7장). */
interface ImportMetaEnv {
  readonly VITE_KAKAO_JAVASCRIPT_KEY?: string;
}
