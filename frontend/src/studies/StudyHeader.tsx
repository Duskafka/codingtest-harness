import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { Schemas } from '../api/client';
import { appealsPath } from '../appeals/appealText';
import { seasonPath } from '../seasons/queries';
import { statsPath } from '../stats/queries';

/** 스터디 안의 화면. 'day'(그날 상세)와 'member-stats'(다른 멤버의 기록)는 메뉴에 자기 자리가 없어 아무것도 고른 것으로 두지 않는다. */
type StudyScreen = 'today' | 'stats' | 'settlement' | 'season' | 'appeals' | 'detail' | 'settings' | 'day' | 'member-stats';

/**
 * 스터디 안 화면들의 머리: 스터디 이름과 화면 메뉴. 모든 화면이 같은 메뉴를 같은 순서로 두고, 지금 화면은 링크 대신 글자로 둔다.
 * 혼자 쓰기에는 이의함이 없고(R15), 설정은 방장에게만 보인다. 주소로 바로 열었으면 링크가 아닌 지금 화면으로만 나온다.
 */
export function StudyHeader({
  study,
  current,
  children,
}: {
  study: Pick<Schemas['StudyDetailResponse'], 'id' | 'name' | 'mode' | 'myRole'>;
  current: StudyScreen;
  /** 이름 옆에 두는 버튼 (공유) */
  children?: ReactNode;
}) {
  const base = `/studies/${String(study.id)}`;
  const screens: { screen: StudyScreen; label: string; to: string }[] = [
    { screen: 'today', label: '오늘 현황', to: `${base}/today` },
    { screen: 'stats', label: current === 'member-stats' ? '내 기록' : '기록', to: statsPath(study.id) },
    { screen: 'settlement', label: '정산', to: `${base}/settlement` },
    { screen: 'season', label: '기수 요약', to: seasonPath(study.id) },
    ...(study.mode === 'GROUP' || current === 'appeals'
      ? [{ screen: 'appeals' as const, label: '이의함', to: appealsPath(study.id) }]
      : []),
    { screen: 'detail', label: '스터디 정보', to: base },
    ...(study.myRole === 'OWNER' || current === 'settings'
      ? [{ screen: 'settings' as const, label: '스터디 설정', to: `${base}/settings` }]
      : []),
  ];
  return (
    <header className="study-header">
      <div className="page-head">
        <h1>{study.name}</h1>
        {children}
      </div>
      <nav className="study-nav" aria-label="스터디 메뉴">
        {screens.map(({ screen, label, to }) =>
          screen === current ? (
            <span key={screen} aria-current="page">
              {label}
            </span>
          ) : (
            <Link key={screen} to={to}>
              {label}
            </Link>
          ),
        )}
      </nav>
    </header>
  );
}
