import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link, Outlet, useNavigate } from 'react-router';
import { logout } from '../api/client';
import { announceSignOut, onSignOut } from '../auth/signOutChannel';
import { endSession, meQueryKey, signOutKey, useMe, type Me } from '../auth/useMe';
import { forgetPreviousUser, forgetThisDevice, invalidatePush, pushEnableKey } from '../push/usePushDevice';

/** 모든 화면의 틀: 머리글(서비스 이름, 로그인했으면 내 풀이·GitHub 연결·알림 설정·내 이름·내 계정·로그아웃)과 본문. */
export function RootLayout() {
  const me = useMe();
  const queryClient = useQueryClient();
  const userChanges = useUserChanges(me.data);
  useEffect(
    () =>
      onSignOut(() => {
        // 로그아웃한 탭 자신은 이미 끝냈다(UserMenu). 내 정보를 아직 받는 중인 탭(undefined)도 끝내서, 로그아웃 전의 답이 늦게 와도 쓰지 않게 한다
        if (queryClient.getQueryData(meQueryKey) !== null) {
          void endSession(queryClient);
        }
      }),
    [queryClient],
  );
  return (
    <div className="app">
      <header className="app-header">
        <div className="app-header-inner">
          <Link to="/" className="brand">
            studybot
          </Link>
          {me.data ? <UserMenu me={me.data} /> : null}
        </div>
      </header>
      <main className="app-main">
        {/* 사용자가 바뀌면 화면을 새로 만든다. 앞사람이 적던 것과 보던 것이 남지 않는다 */}
        <Outlet key={userChanges} />
      </main>
    </div>
  );
}

/** 로그인했던 사람이 다른 사람으로 바뀌거나 로그아웃한 횟수. 아직 모르는 동안(undefined)과 처음 로그인한 것은 세지 않는다. */
function useUserChanges(me: Me | null | undefined): number {
  const [seen, setSeen] = useState<{ userId: number | null; changes: number }>({ userId: null, changes: 0 });
  const userId = me === undefined ? seen.userId : (me?.id ?? null);
  if (userId === seen.userId) {
    return seen.changes;
  }
  const changes = seen.userId === null ? seen.changes : seen.changes + 1;
  setSeen({ userId, changes });
  return changes;
}

function UserMenu({ me }: { me: Me }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  // 알림을 등록하는 동안에는 로그아웃하지 않는다. 등록이 로그아웃 뒤에 끝나 앞 사용자의 구독이 남지 않게 한다
  // (사람이 정함 2026-12-14 "서로 막기". 로그아웃하는 동안 등록을 막는 쪽은 usePushDevice)
  const enabling = useIsMutating({ mutationKey: pushEnableKey }) > 0;
  // 계정을 삭제하는 중에도 로그아웃하지 않는다. 먼저 나가면 삭제하지 못했을 때 알릴 화면이 없다 (AccountPage)
  const signingOut = useIsMutating({ mutationKey: signOutKey }) > 0;
  // 앞사람이 로그아웃하지 않아(세션 만료 등) 구독이 남은 브라우저면 해제한다. 그 사람의 알림이 이 사람에게 뜨지 않게 한다
  // (S16 후속, 사람이 정함 2026-12-27)
  useEffect(() => {
    void forgetPreviousUser(me.id).then((forgotten) => {
      if (forgotten) {
        void invalidatePush(queryClient);
      }
    });
  }, [me.id, queryClient]);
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
      // 데이터를 지우고, 로그인하지 않은 상태로 홈(랜딩)에 간다. 다른 탭도 앞사람의 화면을 지운다
      await endSession(queryClient);
      announceSignOut();
      await navigate('/');
    },
  });
  return (
    <>
      <nav className="main-nav" aria-label="내 메뉴">
        <Link to="/solves">내 풀이</Link>
        <Link to="/github">GitHub 연결</Link>
        <Link to="/notifications">알림 설정</Link>
      </nav>
      <div className="user-menu">
        {me.avatarUrl ? <img className="avatar" src={me.avatarUrl} alt="" width={28} height={28} /> : null}
        <span className="user-login">{me.githubLogin}</span>
        <Link to="/account">내 계정</Link>
        <button
          type="button"
          className="sign-out"
          onClick={() => {
            if (queryClient.isMutating({ mutationKey: pushEnableKey }) > 0) {
              return;
            }
            signOut.mutate();
          }}
          disabled={signingOut || enabling}
        >
          로그아웃
        </button>
        {signOut.isError ? (
          <span className="notice-inline" role="alert">
            로그아웃하지 못했어요. 다시 눌러 주세요.
          </span>
        ) : null}
      </div>
    </>
  );
}
