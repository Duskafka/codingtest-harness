import { Link } from 'react-router';

/** 아직 만들지 않은 화면. 알림·카드·디스코드 링크가 가리키는 경로(product.md 2.6 '화면 경로')를 먼저 열어 둔다. S16 다음 PR들이 바꾼다. */
export function ComingSoonPage({ title }: { title: string }) {
  return (
    <section className="page">
      <h1>{title}</h1>
      <p className="muted">이 화면은 아직 준비 중이에요.</p>
      <p>
        <Link to="/">홈으로</Link>
      </p>
    </section>
  );
}
