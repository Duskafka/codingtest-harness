import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { api, unwrap, type Schemas } from '../api/client';
import { describeMyDay } from './myDay';

export function todayQueryKey(studyId: number) {
  return ['studies', studyId, 'today'] as const;
}

const MODE_LABELS: Record<Schemas['StudySummaryResponse']['mode'], string> = { GROUP: '그룹', SOLO: '혼자' };

/**
 * 내 스터디 목록의 카드 하나. 오늘 내 상태는 스터디마다 오늘 현황을 불러와 내 줄만 보여 준다
 * (사람이 정함 2026-11-30 "스터디마다 /today 호출 + 제안": 목록 응답에 오늘 상태가 없어 PR의 스펙 변경 제안에 올림).
 */
export function StudyCard({ study, userId }: { study: Schemas['StudySummaryResponse']; userId: number }) {
  const today = useQuery({
    queryKey: todayQueryKey(study.id),
    queryFn: async () =>
      unwrap(await api.GET('/api/studies/{studyId}/today', { params: { path: { studyId: study.id } } })),
  });
  return (
    <Link to={`/studies/${String(study.id)}/today`} className="study-card">
      <div className="study-card-head">
        <span className="study-name">{study.name}</span>
        <span className="badges">
          {study.myRole === 'OWNER' ? <span className="badge">방장</span> : null}
          <span className="badge badge-quiet">{MODE_LABELS[study.mode]}</span>
        </span>
      </div>
      <TodayLine today={today} userId={userId} />
    </Link>
  );
}

function TodayLine({
  today,
  userId,
}: {
  today: ReturnType<typeof useQuery<Schemas['StudyDayStatusResponse']>>;
  userId: number;
}) {
  if (today.isPending) {
    return <p className="study-today muted">오늘 상태를 불러오는 중…</p>;
  }
  if (today.isError) {
    return <p className="study-today muted">오늘 상태를 불러오지 못했어요.</p>;
  }
  const day = describeMyDay(today.data, userId);
  return (
    <p className="study-today">
      <span className="muted">오늘</span>
      <span className={`status status-${day.tone}`}>{day.label}</span>
      {day.progress !== undefined ? <span>{day.progress}</span> : null}
      {day.deadline !== undefined ? <span className="muted">마감 {day.deadline}</span> : null}
    </p>
  );
}
