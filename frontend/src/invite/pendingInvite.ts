/**
 * 로그인하러 가는 동안 초대 토큰을 이 탭에 잠깐 둔다. 서버는 로그인 뒤 늘 홈(/)으로 보내므로, 홈이 이 값을 꺼내 초대 화면으로
 * 돌려보낸다 (사람이 정함 2026-12-06 "브라우저에 잠깐 저장"). 꺼내면 바로 지운다.
 * 저장소를 쓸 수 없는 환경(사생활 보호 모드 등)에서는 조용히 넘어간다. 그때는 링크를 다시 열면 된다.
 */
const KEY = 'studybot.pendingInvite';

export function savePendingInvite(token: string): void {
  try {
    sessionStorage.setItem(KEY, token);
  } catch {
    // 저장할 수 없으면 로그인 뒤 링크를 다시 열면 된다
  }
}

export function takePendingInvite(): string | null {
  try {
    const token = sessionStorage.getItem(KEY);
    sessionStorage.removeItem(KEY);
    return token;
  } catch {
    return null;
  }
}

/**
 * 초대 화면 주소. 토큰은 # 뒤에 둔다 (사람이 정함 2026-12-06 "/invite#토큰"). 그래서 화면을 여는 요청과 Referer에는 토큰이 없다.
 * 미리보기·수락 API는 경로에 토큰을 실어 보내므로, 그 경로는 Nginx 접속 기록에서 뺀다 (deploy/web/nginx/default.conf).
 */
export function invitePath(token: string): string {
  return `/invite#${token}`;
}
