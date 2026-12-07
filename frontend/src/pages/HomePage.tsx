import { useEffect } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { isLoginUnknown, useMe } from '../auth/useMe';
import { GITHUB_SETUP_PARAM, githubSetupResult, type GithubSetupState } from '../github/setupReturn';
import { invitePath, takePendingInvite } from '../invite/pendingInvite';
import { Loading } from '../components/Notice';
import { LoginCheckFailed } from '../components/RequireLogin';
import { LandingPage } from './LandingPage';
import { MyStudiesPage } from './MyStudiesPage';

/**
 * 홈 (/). 로그인 뒤 서버가 보내는 곳이다 (api.md 4.5). 로그인하지 않았으면 랜딩(화면 1), 했으면 내 스터디(화면 2).
 * 로그인 전에 열었던 초대가 있으면 그 초대 화면으로 보낸다. GitHub App을 설치하고 돌아왔으면(`?github_setup=`) GitHub 연결 화면으로
 * 보낸다 (사람이 정함 2026-12-06 "홈이 /github로 보내기").
 */
export function HomePage() {
  const me = useMe();
  const navigate = useNavigate();
  const loggedIn = me.data != null;
  const [searchParams] = useSearchParams();
  const githubSetup = githubSetupResult(searchParams.get(GITHUB_SETUP_PARAM));
  useEffect(() => {
    if (!loggedIn) {
      return;
    }
    // 설치 뒤 GitHub가 보낸 Setup URL에서 서버가 홈으로 보냈다. 연결 화면이 설치를 잠시 자동으로 다시 확인한다
    if (githubSetup !== null) {
      void navigate('/github', { replace: true, state: { githubSetup } satisfies GithubSetupState });
      return;
    }
    // 로그인하러 가기 전에 연 초대가 있으면 그 화면으로 돌아간다 (서버는 로그인 뒤 늘 홈으로 보냄, 사람이 정함 2026-12-06)
    const token = takePendingInvite();
    if (token !== null) {
      void navigate(invitePath(token), { replace: true });
    }
  }, [loggedIn, githubSetup, navigate]);
  if (me.isPending || (loggedIn && githubSetup !== null)) {
    return <Loading />;
  }
  // 받아 둔 답이 있으면 다시 조회가 실패해도 그대로 둔다(내 스터디 또는 랜딩). 처음부터 확인하지 못했으면 다시 시도를 보여 준다 (PR #65 리뷰)
  if (me.data) {
    return <MyStudiesPage />;
  }
  if (isLoginUnknown(me)) {
    return (
      <section className="page">
        <LoginCheckFailed me={me} />
      </section>
    );
  }
  return <LandingPage />;
}
