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
};
