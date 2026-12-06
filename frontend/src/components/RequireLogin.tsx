import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { LOGIN_URL } from '../api/client';
import { useMe } from '../auth/useMe';
import { RECEIVED_INFO } from '../pages/LandingPage';
import { ErrorNotice, Loading } from './Notice';

/**
 * 로그인해야 쓰는 화면의 입구. 로그인했으면 화면을, 로그인하지 않았으면(401) 로그인 안내를 보여 준다.
 * 로그인 여부를 확인하지 못하면(서버 오류) 로그인 안내 대신 서버 안내와 다시 시도를 보여 준다 (PR #65 리뷰).
 * 한 번 확인한 뒤 다시 조회하다 실패하면 받아 둔 사용자로 화면을 그대로 둔다.
 */
export function RequireLogin({ title, reason, children }: { title: string; reason: string; children: ReactNode }) {
  const me = useMe();
  if (me.isPending) {
    return <Loading />;
  }
  if (me.data) {
    return children;
  }
  if (me.isError) {
    return (
      <section className="page">
        <h1>{title}</h1>
        <ErrorNotice error={me.error} fallback="로그인 정보를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요." />
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void me.refetch();
            }}
            disabled={me.isFetching}
          >
            다시 시도
          </button>
        </div>
      </section>
    );
  }
  return <LoginFirst title={title} reason={reason} />;
}

/** 로그인하지 않고 열었을 때. 랜딩처럼 받는 정보와 처리방침을 함께 보여 준다. */
function LoginFirst({ title, reason }: { title: string; reason: string }) {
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
