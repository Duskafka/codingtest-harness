import { useRef, useState, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { Link } from 'react-router';
import type { Schemas } from '../api/client';
import { appealsPath } from '../appeals/appealText';
import { seasonPath } from '../seasons/queries';
import { statsPath } from '../stats/queries';
import { formatStudyDay } from './ruleText';

/** 스터디 안의 화면. 'day'(그날 상세)와 'member-stats'(다른 멤버의 기록)는 메뉴에 자기 자리가 없어 아무것도 고른 것으로 두지 않는다. */
type StudyScreen = 'today' | 'stats' | 'settlement' | 'season' | 'appeals' | 'detail' | 'settings' | 'day' | 'member-stats';

/** 좁은 화면에서 '더 보기' 뒤로 접는 화면. 지금 화면은 접지 않는다. 자주 여는 넷(오늘 현황·기록·정산·이의함)은 늘 보인다. */
const FOLDED: readonly StudyScreen[] = ['season', 'detail', 'settings'];

/**
 * 스터디 안 화면들의 머리: 출석부 표지처럼 이름표(스터디 이름, 기수, 멤버 수)와 화면 메뉴(색인표)를 둔다. 모든 화면이 같은 메뉴를 같은 순서로 두고, 지금 화면은 링크 대신 글자로 둔다.
 * 혼자 쓰기에는 이의함이 없고(R15), 설정은 방장에게만 보인다. 주소로 바로 열었으면 링크가 아닌 지금 화면으로만 나온다.
 */
export function StudyHeader({
  study,
  current,
  children,
}: {
  study: Pick<Schemas['StudyDetailResponse'], 'id' | 'name' | 'mode' | 'myRole' | 'season' | 'memberCount'>;
  current: StudyScreen;
  /** 이름 옆에 두는 버튼 (공유) */
  children?: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const nav = useRef<HTMLElement>(null);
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
  // 접는 화면을 보고 있으면 그 이름이 한 자리를 쓰니 이의함도 접는다. 한 줄에 다 들어간다
  const folded = (screen: StudyScreen) =>
    !open && screen !== current && (FOLDED.includes(screen) || (screen === 'appeals' && FOLDED.includes(current)));
  const { seq, startDay, endDay } = study.season;
  return (
    <header className="study-header">
      <div className="study-cover">
        <div className="name-label">
          <h1>{study.name}</h1>
          <p>
            {`${String(seq)}기(${formatStudyDay(startDay)} ~ ${formatStudyDay(endDay)})`}
            {study.mode === 'GROUP' ? `, 멤버 ${String(study.memberCount)}명` : ''}
          </p>
        </div>
        {children}
      </div>
      <nav ref={nav} className="study-nav" aria-label="스터디 메뉴">
        {screens.map(({ screen, label, to }) =>
          screen === current ? (
            <span key={screen} aria-current="page">
              {label}
            </span>
          ) : (
            <Link key={screen} to={to} className={folded(screen) ? 'study-nav-folded' : undefined}>
              {label}
            </Link>
          ),
        )}
        {/* 넓은 화면에서는 모두 보여 CSS가 이 버튼을 감춘다 */}
        <button
          type="button"
          className="study-nav-more"
          aria-expanded={open}
          aria-label={open ? '메뉴 접기' : '메뉴 더 보기'}
          onClick={() => {
            const first = nav.current?.querySelector<HTMLElement>('.study-nav-folded');
            flushSync(() => {
              setOpen(!open);
            });
            // 펼친 메뉴는 이 버튼보다 앞에 있다. 키보드로 열었을 때 지나치지 않게 첫 메뉴로 옮긴다
            if (!open) {
              first?.focus();
            }
          }}
        >
          {open ? '접기' : '더 보기'}
        </button>
      </nav>
    </header>
  );
}
