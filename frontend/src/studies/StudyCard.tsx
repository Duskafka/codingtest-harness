import { Link } from 'react-router';
import type { Schemas } from '../api/client';
import { closingPhase } from './closing';
import { GoalCells } from './GoalCells';
import { describeMyDay, type MyDay } from './myDay';
import { formatStudyDay } from './ruleText';

const MODE_LABELS: Record<Schemas['MyStudyResponse']['mode'], string> = { GROUP: '그룹', SOLO: '혼자' };

/**
 * 내 스터디 목록의 카드 하나. 오늘 내 상태는 목록 응답의 `today`로 그린다 (api.md 4.4, 사람이 정함 2026-12-01 PR #44 스펙 변경
 * 제안 1). 스터디마다 오늘 현황을 따로 부르지 않는다. 닫힌 스터디는 목록에 남고, 오늘 내 상태 대신 닫힌 날을 보여 준다 (S23).
 * 내 지금 스트릭은 카드마다 숫자로만 보인다 (S26, product.md 2.3 '숫자만'). 자세한 기록은 화면 13이다.
 */
export function StudyCard({ study }: { study: Schemas['MyStudyResponse'] }) {
  const day = describeMyDay(study.today, study.timezone);
  const phase = closingPhase(study, study.today.studyDay);
  return (
    <Link to={`/studies/${String(study.id)}/today`} className={phase === 'CLOSED' ? 'study-card study-card-closed' : 'study-card'}>
      <div className="study-card-head name-label">
        <span className="study-name">{study.name}</span>
        <span className="badges">
          {study.myRole === 'OWNER' ? <span className="badge">방장</span> : null}
          <span className="badge badge-quiet">{MODE_LABELS[study.mode]}</span>
          {phase === 'OPEN' ? null : <span className="badge badge-quiet">{phase === 'CLOSING' ? '오늘까지' : '닫힘'}</span>}
        </span>
      </div>
      {phase === 'CLOSED' && study.closingDay != null ? (
        <p className="study-today">
          <span className="muted">{`${formatStudyDay(study.closingDay)}에 닫힌 스터디예요.`}</span>
        </p>
      ) : (
        <TodayLine day={day} solved={study.today.solvedCount} goal={study.today.dailyGoal} />
      )}
      <p className="study-streak">{`연속 ${String(study.currentStreak)}일`}</p>
    </Link>
  );
}

function TodayLine({ day, solved, goal }: { day: MyDay; solved: number; goal: number }) {
  return (
    <p className="study-today">
      <span className="muted">오늘</span>
      {day.progress !== undefined ? <GoalCells solved={solved} goal={goal} /> : null}
      <span className={`status status-${day.tone}`}>{day.label}</span>
      {day.progress !== undefined ? <span>{day.progress}</span> : null}
      {day.deadline !== undefined ? <span className="muted">{`마감 ${day.deadline}`}</span> : null}
      {day.timeZoneNote !== undefined ? <span className="muted">{day.timeZoneNote}</span> : null}
    </p>
  );
}
