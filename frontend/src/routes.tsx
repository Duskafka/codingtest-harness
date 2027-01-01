import type { RouteObject } from 'react-router';
import { RootLayout } from './components/RootLayout';
import { AccountPage } from './pages/AccountPage';
import { AdminOpsPage } from './pages/AdminOpsPage';
import { AppealsPage } from './pages/AppealsPage';
import { CreateStudyPage } from './pages/CreateStudyPage';
import { GithubConnectPage } from './pages/GithubConnectPage';
import { HomePage } from './pages/HomePage';
import { InvitePage } from './pages/InvitePage';
import { MySolvesPage } from './pages/MySolvesPage';
import { NotFoundPage } from './pages/NotFoundPage';
import { NotificationSettingsPage } from './pages/NotificationSettingsPage';
import { PrivacyPage } from './pages/PrivacyPage';
import { SeasonPage } from './pages/SeasonPage';
import { SettlementPage } from './pages/SettlementPage';
import { StudyDayPage } from './pages/StudyDayPage';
import { StudyDetailPage } from './pages/StudyDetailPage';
import { StudySettingsPage } from './pages/StudySettingsPage';
import { StudyStatsPage } from './pages/StudyStatsPage';

/**
 * 화면 경로. 알림(웹 푸시)과 카드·디스코드 게시의 링크가 가리키는 경로(product.md 2.6 '화면 경로', S16 만들 것 6)와
 * 그 밖의 화면 경로(2.6 '그 밖의 화면 경로')다.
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
      // 내 풀이 (화면 7). 경로는 사람이 정함 2026-12-12
      { path: 'solves', element: <MySolvesPage /> },
      // 알림 설정 (화면 10). 경로는 사람이 정함 2026-12-14
      { path: 'notifications', element: <NotificationSettingsPage /> },
      // 내 계정과 계정 삭제 (5.16)
      { path: 'account', element: <AccountPage /> },
      // 스터디 상세 (규칙 변경 알림의 경로). 읽기 전용 + 나가기 (사람이 정함 2026-12-12)
      { path: 'studies/:studyId', element: <StudyDetailPage /> },
      // 오늘 현황 (화면 6)과 그날 상세. 면제권(화면 8)은 오늘 현황 안에 둔다 (사람이 정함 2026-12-12)
      { path: 'studies/:studyId/today', element: <StudyDayPage kind="today" /> },
      { path: 'studies/:studyId/days/:date', element: <StudyDayPage kind="day" /> },
      // 기록·통계 (화면 13). 다른 멤버는 ?user={번호}. 경로는 사람이 정함 2026-12-23
      { path: 'studies/:studyId/stats', element: <StudyStatsPage /> },
      // 정산 (화면 11). 경로는 사람이 정함 2026-12-21
      { path: 'studies/:studyId/settlement', element: <SettlementPage /> },
      // 기수 요약과 이어가기 (화면 14, 이어가기 질문·요약 알림의 경로). 지난 기수는 ?seq={번호}. 경로는 사람이 정함 2026-12-24
      { path: 'studies/:studyId/season', element: <SeasonPage /> },
      // 이의함 (화면 12, 이의 알림의 경로). 경로는 사람이 정함 2026-12-22
      { path: 'studies/:studyId/appeals', element: <AppealsPage /> },
      // 스터디 설정 (화면 9, 디스코드 꺼짐 알림의 경로)
      { path: 'studies/:studyId/settings', element: <StudySettingsPage /> },
      // 운영 지표 (관리자). 경로는 사람이 정함 2026-12-23. 운영 Nginx는 /admin/ 아래에서 이 주소만 화면으로 준다
      { path: 'admin/ops', element: <AdminOpsPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
];
