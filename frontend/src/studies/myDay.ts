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

/** 멤버 일 하나의 상태. 목록의 `today`(MyTodayResponse)와 현황의 `members[]`(MemberResponse)가 같은 이름을 쓴다 (api.md 4.4). */
export type DayState = Pick<Schemas['MemberResponse'], 'status' | 'exemptReason' | 'result'>;

export interface DayLabel {
  label: string;
  tone: Tone;
  /**
   * 센 수를 함께 보일지. 쉬는 날·판정하지 않는 날은 센 수가 판정에 쓰이지 않는다.
   * 판정 전 면제권 사용은 보인다. 목표를 채우면 성공이 되고 면제권을 돌려받는다 (R8).
   */
  counted: boolean;
}

const RESULT_LABELS: Record<NonNullable<DayState['result']>, DayLabel> = {
  SUCCESS: { label: '성공', tone: 'good', counted: true },
  FAIL: { label: '실패', tone: 'bad', counted: true },
  EXEMPT_REST: { label: '쉬는 날', tone: 'neutral', counted: false },
  EXEMPT_TICKET: { label: '면제권 사용', tone: 'neutral', counted: false },
};

const deadlineFormat = new Intl.DateTimeFormat('ko-KR', {
  month: 'long',
  day: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
});

/**
 * 멤버 일의 상태 이름. 판정 결과가 있으면 상태보다 먼저 보여 준다 (S10 응답 설명: result가 있으면 status보다 먼저).
 * 내 스터디(화면 2)의 오늘 내 상태와 오늘 현황(화면 6)의 멤버 줄이 함께 쓴다.
 */
export function dayStatusLabel(day: DayState): DayLabel {
  if (day.result != null) {
    return RESULT_LABELS[day.result];
  }
  switch (day.status) {
    case 'DONE':
      return { label: '완료', tone: 'good', counted: true };
    case 'REMAINING':
      return { label: '남음', tone: 'warn', counted: true };
    case 'EXEMPT':
      return day.exemptReason === 'REST_DAY'
        ? { label: '쉬는 날', tone: 'neutral', counted: false }
        : { label: '면제권 사용', tone: 'neutral', counted: true };
    case 'NOT_JUDGED':
      return { label: '판정하지 않는 날', tone: 'neutral', counted: false };
  }
}

/** 센 수/하루 목표 ("1/2문제"). */
export function progressText(solvedCount: number, dailyGoal: number): string {
  return `${String(solvedCount)}/${String(dailyGoal)}문제`;
}

/**
 * 목록 한 줄의 오늘 내 상태(`today`, api.md 4.4)를 화면 2의 '오늘 내 상태'로 바꾼다.
 * 마감은 아직 남았을 때만, 브라우저의 지역 시간으로 보여 준다.
 */
export function describeMyDay(today: Schemas['MyTodayResponse']): MyDay {
  const { label, tone, counted } = dayStatusLabel(today);
  const remaining = today.result == null && today.status === 'REMAINING';
  return {
    label,
    tone,
    progress: counted ? progressText(today.solvedCount, today.dailyGoal) : undefined,
    deadline: remaining ? deadlineFormat.format(new Date(today.endsAt)) : undefined,
  };
}
