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

/** 스터디 일(yyyy-MM-dd)에서 며칠 앞뒤의 스터디 일. 날짜만 있는 값이라 UTC 자정으로 센다. */
export function addDays(day: string, days: number): string {
  const [year = 0, month = 1, date = 1] = day.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, date + days)).toISOString().slice(0, 10);
}

/**
 * 시각을 그 스터디 일 날짜의 0시부터 센 "24:00"·"26:30"으로. 하루 기준 시각이 자정이면 마감은 24:00, 새벽 2시면 26:00이에요.
 * 공유 카드의 마감 표기(5.9 '카드 예시', 사람이 정함 2026-11-28)와 같게 보이려는 것이다.
 */
export function formatDayClock(instant: string, studyDay: string, timeZone: string): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(instant));
  const part = (type: Intl.DateTimeFormatPartTypes) => Number(parts.find((candidate) => candidate.type === type)?.value);
  const [year = 0, month = 1, date = 1] = studyDay.split('-').map(Number);
  const daysAfter = Math.round(
    (Date.UTC(part('year'), part('month') - 1, part('day')) - Date.UTC(year, month - 1, date)) / 86_400_000,
  );
  const hours = part('hour') + 24 * daysAfter;
  return `${String(hours).padStart(2, '0')}:${String(part('minute')).padStart(2, '0')}`;
}

/** 시각이 어느 시간대 기준인지 알리는 문장. 초대 화면과 같은 말이다. */
export function timeZoneNote(timeZone: string): string {
  return timeZone === 'Asia/Seoul' ? '시각은 한국 시간 기준이에요.' : `시각은 ${timeZone} 기준이에요.`;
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
