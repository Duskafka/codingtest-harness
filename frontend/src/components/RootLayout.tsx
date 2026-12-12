import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Link, Outlet, useNavigate } from 'react-router';
import { logout } from '../api/client';
import { meQueryKey, useMe, type Me } from '../auth/useMe';

/** 모든 화면의 틀: 머리글(서비스 이름, 로그인했으면 내 풀이·GitHub 연결·내 이름·로그아웃)과 본문. */
export function RootLayout() {
  const me = useMe();
  return (
    <div className="app">
      <header className="app-header">
        <Link to="/" className="brand">
          studybot
        </Link>
        {me.data ? <UserMenu me={me.data} /> : null}
      </header>
      <main className="app-main">
        <Outlet />
      </main>
    </div>
  );
}

function UserMenu({ me }: { me: Me }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const signOut = useMutation({
    mutationFn: logout,
    onSuccess: async () => {
      // 다른 사람의 데이터가 캐시에 남지 않게 지우고, 로그인하지 않은 상태로 홈(랜딩)에 간다
      // 내 정보(['me'])만 남긴다. ['me', 'solves', …]처럼 'me'로 시작하는 다른 조회도 지운다
      queryClient.removeQueries({
        predicate: (query) => !(query.queryKey.length === meQueryKey.length && query.queryKey[0] === meQueryKey[0]),
      });
      // 로그아웃 전에 시작한 내 정보 조회가 늦게 도착해 로그인 상태를 되살리지 않게 먼저 취소한다
      await queryClient.cancelQueries({ queryKey: meQueryKey, exact: true });
      queryClient.setQueryData(meQueryKey, null);
      await navigate('/');
    },
  });
  return (
    <div className="user-menu">
      <Link to="/solves" className="user-menu-link">
        내 풀이
      </Link>
      <Link to="/github" className="user-menu-link">
        GitHub 연결
      </Link>
      {me.avatarUrl ? <img className="avatar" src={me.avatarUrl} alt="" width={28} height={28} /> : null}
      <span className="user-login">{me.githubLogin}</span>
      <button
        type="button"
        className="button button-quiet"
        onClick={() => {
          signOut.mutate();
        }}
        disabled={signOut.isPending}
      >
        로그아웃
      </button>
      {signOut.isError ? (
        <span className="notice-inline" role="alert">
          로그아웃하지 못했어요. 다시 눌러 주세요.
        </span>
      ) : null}
    </div>
  );
}
