import { Link } from 'react-router';
import { LOGIN_URL } from '../api/client';
import { RECEIVED_INFO } from '../pages/LandingPage';

/** 로그인이 필요한 화면을 로그인하지 않고 열었을 때. 랜딩처럼 받는 정보와 처리방침을 함께 보여 준다. */
export function LoginFirst({ title, reason }: { title: string; reason: string }) {
  return (
    <section className="page">
      <h1>{title}</h1>
      <p>{reason}</p>
      <p>
        <a className="button button-primary" href={LOGIN_URL}>
          GitHub로 로그인
        </a>
      </p>
      <p className="landing-consent">
        받는 정보: {RECEIVED_INFO}뿐이에요. <Link to="/privacy">개인정보처리방침</Link>
      </p>
    </section>
  );
}
