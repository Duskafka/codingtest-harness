import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';
import { Link, Outlet, useNavigate } from 'react-router';
import { logout } from '../api/client';
import { meQueryKey, signOutKey, useMe, type Me } from '../auth/useMe';
import { forgetThisDevice, invalidatePush, pushEnableKey } from '../push/usePushDevice';

/** 모든 화면의 틀: 머리글(서비스 이름, 로그인했으면 내 풀이·GitHub 연결·알림 설정·내 이름·로그아웃)과 본문. */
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
  // 알림을 등록하는 동안에는 로그아웃하지 않는다. 등록이 로그아웃 뒤에 끝나 앞 사용자의 구독이 남지 않게 한다
  // (사람이 정함 2026-12-14 "서로 막기". 로그아웃하는 동안 등록을 막는 쪽은 usePushDevice)
  const enabling = useIsMutating({ mutationKey: pushEnableKey }) > 0;
  const signOut = useMutation({
    mutationKey: signOutKey,
    // 로그아웃 전에 이 기기의 알림 구독을 지운다. 같은 기기를 다른 사람이 써도 앞 사람의 알림이 뜨지 않게 한다
    // (사람이 정함 2026-12-14 "로그아웃 전에 이 기기 구독 지움"). 지우지 못해도 로그아웃은 한다
    mutationFn: async () => {
      await forgetThisDevice(me.id);
      await logout();
    },
    // 로그아웃이 실패해도 이 기기 구독은 이미 지웠다. 알림 설정 화면이 받는 중으로 남지 않게 다시 읽는다 (CodeRabbit #94)
    // 다시 받기는 기다리지 않는다. 기다리면 서버가 느릴 때 실패 안내가 늦고 그동안 버튼이 꺼져 있다
    onError: () => {
      void invalidatePush(queryClient);
    },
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
      <Link to="/notifications" className="user-menu-link">
        알림 설정
      </Link>
      {me.avatarUrl ? <img className="avatar" src={me.avatarUrl} alt="" width={28} height={28} /> : null}
      <span className="user-login">{me.githubLogin}</span>
      <button
        type="button"
        className="button button-quiet"
        onClick={() => {
          if (queryClient.isMutating({ mutationKey: pushEnableKey }) > 0) {
            return;
          }
          signOut.mutate();
        }}
        disabled={signOut.isPending || enabling}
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
