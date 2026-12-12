import { Link } from 'react-router';

/** 멤버가 아니거나(탈퇴 포함) 없는 스터디. 서버는 둘을 가르지 않고 404를 준다 (api.md 4.4 권한). */
export function StudyNotFound({ title }: { title: string }) {
  return (
    <section className="page">
      <h1>{title}</h1>
      <p className="notice notice-error" role="alert">
        스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.
      </p>
      <p>
        <Link to="/">홈으로</Link>
      </p>
    </section>
  );
}
