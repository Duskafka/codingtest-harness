import type { RouteObject } from 'react-router';
import { RootLayout } from './components/RootLayout';
import { ComingSoonPage } from './pages/ComingSoonPage';
import { CreateStudyPage } from './pages/CreateStudyPage';
import { GithubConnectPage } from './pages/GithubConnectPage';
import { HomePage } from './pages/HomePage';
import { InvitePage } from './pages/InvitePage';
import { NotFoundPage } from './pages/NotFoundPage';
import { PrivacyPage } from './pages/PrivacyPage';

/**
 * 화면 경로. 알림(웹 푸시)과 카드·디스코드 게시의 링크가 가리키는 경로(product.md 2.6 '화면 경로', S16 만들 것 6)는
 * 먼저 열어 두고, 화면 묶음 PR마다 '준비 중'을 실제 화면으로 바꾼다.
 */
export const routes: RouteObject[] = [
  {
    element: <RootLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'privacy', element: <PrivacyPage /> },
      { path: 'studies/new', element: <CreateStudyPage /> },
      // 초대 링크. 토큰은 # 뒤에 있다 (사람이 정함 2026-12-06)
      { path: 'invite', element: <InvitePage /> },
      // GitHub 연결 (화면 5). 경로는 사람이 정함 2026-12-06
      { path: 'github', element: <GithubConnectPage /> },
      { path: 'studies/:studyId', element: <ComingSoonPage title="스터디 상세" /> },
      { path: 'studies/:studyId/today', element: <ComingSoonPage title="오늘 현황" /> },
      { path: 'studies/:studyId/days/:date', element: <ComingSoonPage title="그날 상세" /> },
      { path: 'studies/:studyId/settings', element: <ComingSoonPage title="스터디 설정" /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
];
