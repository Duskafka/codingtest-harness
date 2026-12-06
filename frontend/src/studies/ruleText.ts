import type { Schemas } from '../api/client';

type Rule = Schemas['RulePreview'];
type DayOfWeek = Rule['restDays'][number];

/** 월요일부터 순서. 쉬는 요일을 보낼 때도 이 순서다. */
export const DAYS_OF_WEEK: readonly { value: DayOfWeek; label: string }[] = [
  { value: 'MONDAY', label: '월' },
  { value: 'TUESDAY', label: '화' },
  { value: 'WEDNESDAY', label: '수' },
  { value: 'THURSDAY', label: '목' },
  { value: 'FRIDAY', label: '금' },
  { value: 'SATURDAY', label: '토' },
  { value: 'SUNDAY', label: '일' },
];

const won = new Intl.NumberFormat('ko-KR');

/** 스터디 일(yyyy-MM-dd)을 "12월 7일"로. 날짜만 있는 값이라 시간대로 바꾸지 않는다. */
export function formatStudyDay(day: string): string {
  const [, month, date] = day.split('-').map(Number);
  return `${String(month)}월 ${String(date)}일`;
}

/**
 * 시각을 "12월 13일 오후 12:00"으로. 시간대를 주면 그 시간대(스터디 시간대)로, 안 주면 브라우저 지역 시간으로 보인다.
 * 초대·스터디 화면은 "시각은 스터디 시간대 기준"이라고 안내하므로 스터디 시간대를 넘긴다.
 */
export function formatInstant(instant: string, timeZone?: string): string {
  return new Intl.DateTimeFormat('ko-KR', {
    month: 'long',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
    timeZone,
  }).format(new Date(instant));
}

function penaltyText(rule: Pick<Rule, 'penaltyType' | 'fineAmount'>): string {
  switch (rule.penaltyType) {
    case 'NONE':
      return '벌금 없음';
    case 'FINE':
      return `실패 한 번에 벌금 ${won.format(rule.fineAmount)}원`;
    case 'DEPOSIT_REFUND':
      return `보증금 환급 (실패 한 번에 ${won.format(rule.fineAmount)}원씩 깎여요)`;
  }
}

/** 규칙 요약 한 줄씩 (R1 항목). 초대 수락·스터디 만들기 화면이 함께 쓴다. */
export function ruleLines(rule: Rule): string[] {
  const restDays = DAYS_OF_WEEK.filter((day) => rule.restDays.includes(day.value)).map((day) => day.label);
  return [
    `하루 ${String(rule.dailyGoal)}문제`,
    `하루 기준 시각 ${rule.dayBoundary}, 유예 ${String(rule.graceMinutes)}분`,
    restDays.length === 0 ? '쉬는 요일 없음' : `쉬는 요일 ${restDays.join('·')}`,
    penaltyText(rule),
    `기수당 면제권 ${String(rule.exemptionsPerSeason)}개`,
    rule.selfReportMode === 'IMMEDIATE' ? '수동 인증은 바로 인정' : '수동 인증은 방장 승인 필요',
    `기수 ${String(rule.seasonLengthDays)}일`,
  ];
}
