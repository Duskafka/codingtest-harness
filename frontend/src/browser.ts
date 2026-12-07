/**
 * 이 앱 밖의 주소로 이동한다 (GitHub App 설치 화면 등). 테스트가 jsdom의 실제 이동 대신 가짜로 바꿔 끼울 수 있게 객체로 둔다.
 */
export const browser = {
  assign(url: string): void {
    window.location.assign(url);
  },
};
