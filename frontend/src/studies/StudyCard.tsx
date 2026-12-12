import { Link } from 'react-router';
import type { Schemas } from '../api/client';
import { describeMyDay } from './myDay';

const MODE_LABELS: Record<Schemas['MyStudyResponse']['mode'], string> = { GROUP: '그룹', SOLO: '혼자' };

/**
 * 내 스터디 목록의 카드 하나. 오늘 내 상태는 목록 응답의 `today`로 그린다 (api.md 4.4, 사람이 정함 2026-12-01 PR #44 스펙 변경
 * 제안 1). 스터디마다 오늘 현황을 따로 부르지 않는다.
 */
export function StudyCard({ study }: { study: Schemas['MyStudyResponse'] }) {
  const day = describeMyDay(study.today, study.timezone);
  return (
    <Link to={`/studies/${String(study.id)}/today`} className="study-card">
      <div className="study-card-head">
        <span className="study-name">{study.name}</span>
        <span className="badges">
          {study.myRole === 'OWNER' ? <span className="badge">방장</span> : null}
          <span className="badge badge-quiet">{MODE_LABELS[study.mode]}</span>
        </span>
      </div>
      <p className="study-today">
        <span className="muted">오늘</span>
        <span className={`status status-${day.tone}`}>{day.label}</span>
        {day.progress !== undefined ? <span>{day.progress}</span> : null}
        {day.deadline !== undefined ? <span className="muted">{`마감 ${day.deadline}`}</span> : null}
        {day.timeZoneNote !== undefined ? <span className="muted">{day.timeZoneNote}</span> : null}
      </p>
    </Link>
  );
}
