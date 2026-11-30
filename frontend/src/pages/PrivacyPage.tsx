import { Link } from 'react-router';
import { RECEIVED_INFO } from './LandingPage';

/**
 * 개인정보처리방침 자리 화면 (사람이 정함 2026-11-30 "/privacy 자리 화면"). 본문과 게시 위치는 사람 할 일 H-08이다.
 * 확정된 사실(로그인 때 받는 정보)만 적는다.
 */
export function PrivacyPage() {
  return (
    <section className="page">
      <h1>개인정보처리방침</h1>
      <p>로그인할 때 GitHub에서 받는 정보는 {RECEIVED_INFO}예요.</p>
      <p className="muted">처리방침 전문은 서비스를 공개하기 전에 이곳에 게시해요.</p>
      <p>
        <Link to="/">홈으로</Link>
      </p>
    </section>
  );
}
