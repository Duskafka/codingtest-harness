import { Link } from 'react-router';

export function NotFoundPage() {
  return (
    <section className="page">
      <p>없는 화면이에요.</p>
      <p>
        <Link to="/">홈으로</Link>
      </p>
    </section>
  );
}
