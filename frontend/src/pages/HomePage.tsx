import { useEffect } from 'react';
import { useNavigate } from 'react-router';
import { useMe } from '../auth/useMe';
import { invitePath, takePendingInvite } from '../invite/pendingInvite';
import { ErrorNotice, Loading } from '../components/Notice';
import { LandingPage } from './LandingPage';
import { MyStudiesPage } from './MyStudiesPage';

/**
 * 홈 (/). 로그인 뒤 서버가 보내는 곳이다 (api.md 4.5). 로그인하지 않았으면 랜딩(화면 1), 했으면 내 스터디(화면 2).
 * 로그인 전에 열었던 초대가 있으면 그 초대 화면으로 보낸다.
 */
export function HomePage() {
  const me = useMe();
  const navigate = useNavigate();
  const loggedIn = me.data != null;
  // 로그인하러 가기 전에 연 초대가 있으면 그 화면으로 돌아간다 (서버는 로그인 뒤 늘 홈으로 보냄, 사람이 정함 2026-12-06)
  useEffect(() => {
    if (!loggedIn) {
      return;
    }
    const token = takePendingInvite();
    if (token !== null) {
      void navigate(invitePath(token), { replace: true });
    }
  }, [loggedIn, navigate]);
  if (me.isPending) {
    return <Loading />;
  }
  if (me.isError) {
    return <ErrorNotice error={me.error} fallback="정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />;
  }
  return me.data ? <MyStudiesPage /> : <LandingPage />;
}
