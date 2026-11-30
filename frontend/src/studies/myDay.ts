import type { Schemas } from '../api/client';

export type Tone = 'good' | 'warn' | 'bad' | 'neutral';

export interface MyDay {
  /** 상태 이름 (완료·남음·면제권 사용·쉬는 날·성공·실패…) */
  label: string;
  tone: Tone;
  /** 센 수/하루 목표. 판정하지 않는 날·면제면 없음 */
  progress: string | undefined;
  /** 아직 남았으면 마감 시각(그날이 끝나는 시각) */
  deadline: string | undefined;
}

const RESULT_LABELS: Record<NonNullable<Schemas['MemberResponse']['result']>, [string, Tone]> = {
  SUCCESS: ['성공', 'good'],
  FAIL: ['실패', 'bad'],
  EXEMPT_REST: ['쉬는 날', 'neutral'],
  EXEMPT_TICKET: ['면제권 사용', 'neutral'],
};

const deadlineFormat = new Intl.DateTimeFormat('ko-KR', {
  month: 'long',
  day: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
});

/**
 * 오늘 현황(GET /api/studies/{id}/today)에서 내 줄을 화면 2의 '오늘 내 상태'로 바꾼다.
 * 판정 결과가 있으면 상태보다 먼저 보여 준다 (S10 응답 설명: result가 있으면 status보다 먼저).
 * 마감은 브라우저의 지역 시간으로 보여 준다.
 */
export function describeMyDay(today: Schemas['StudyDayStatusResponse'], userId: number): MyDay {
  const mine = today.members.find((member) => member.userId === userId);
  if (mine === undefined) {
    return { label: '판정하지 않는 날', tone: 'neutral', progress: undefined, deadline: undefined };
  }
  const progress = `${String(mine.solvedCount)}/${String(today.dailyGoal)}문제`;
  if (mine.result != null) {
    const [label, tone] = RESULT_LABELS[mine.result];
    const counted = mine.result === 'SUCCESS' || mine.result === 'FAIL';
    return { label, tone, progress: counted ? progress : undefined, deadline: undefined };
  }
  switch (mine.status) {
    case 'DONE':
      return { label: '완료', tone: 'good', progress, deadline: undefined };
    case 'REMAINING':
      return { label: '남음', tone: 'warn', progress, deadline: deadlineFormat.format(new Date(today.endsAt)) };
    case 'EXEMPT':
      return {
        label: mine.exemptReason === 'REST_DAY' ? '쉬는 날' : '면제권 사용',
        tone: 'neutral',
        progress: undefined,
        deadline: undefined,
      };
    case 'NOT_JUDGED':
      return { label: '판정하지 않는 날', tone: 'neutral', progress: undefined, deadline: undefined };
  }
}
