import { loadKakaoSdk, type KakaoSdk } from './share/kakao';

/**
 * 브라우저에 기대는 일. 테스트가 가짜로 바꿔 끼울 수 있게 객체로 둔다.
 */
export const browser = {
  /** 이 앱 밖의 주소로 이동한다 (GitHub App 설치 화면 등). jsdom은 실제로 이동하지 못한다. */
  assign(url: string): void {
    window.location.assign(url);
  },
  /** 지금 시각(밀리초). 화면은 지금 시각을 여기서만 읽는다 (CLAUDE.md '주입된 시계로만'의 프론트 쪽). */
  now(): number {
    return Date.now();
  },
  /** 새 UUID. 원장 기록의 Idempotency-Key로 쓴다 (5.11). 보안 연결(https, localhost)에서만 된다. */
  randomUuid(): string {
    return crypto.randomUUID();
  },
  /** 클립보드에 넣는다. 보안 연결이 아니거나 권한이 없으면 쓸 수 없어 거짓을 준다. 그때 화면은 직접 복사할 길을 보여 준다. */
  async copyText(text: string): Promise<boolean> {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      return false;
    }
  },
  /** 카카오 JavaScript SDK를 불러와 초기화한다 (5.9). 바깥 스크립트를 받으니 테스트는 가짜 SDK로 바꾼다. */
  loadKakao(key: string): Promise<KakaoSdk> {
    return loadKakaoSdk(key);
  },
};
