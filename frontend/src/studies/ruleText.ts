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

/** 금액을 "1,500원"으로. 음수도 그대로 "-500원"이다 (5.11 '주의할 것': 더 낸 돈은 음수로 보인다). */
export function formatWon(amount: number): string {
  return `${won.format(amount)}원`;
}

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
      return `실패 한 번에 벌금 ${formatWon(rule.fineAmount)}`;
    case 'DEPOSIT_REFUND':
      return `보증금 환급 (실패 한 번에 ${formatWon(rule.fineAmount)}씩 깎여요)`;
  }
}

/** 카드에 금액이 나가는지 한 줄 (S21). 벌금 방식이 없고 꺼져 있으면 나갈 금액이 없어 말하지 않는다. */
function fineAmountLines(rule: Pick<Rule, 'penaltyType' | 'showFineAmount'>): string[] {
  if (rule.showFineAmount) {
    return ['카톡·디스코드 카드에 금액 표시'];
  }
  return rule.penaltyType === 'NONE' ? [] : ['카톡·디스코드 카드에 금액은 표시 안 함'];
}

/** 규칙 요약 한 줄씩 (R1 항목). 초대 수락·스터디 만들기 화면이 함께 쓴다. */
export function ruleLines(rule: Rule): string[] {
  const restDays = DAYS_OF_WEEK.filter((day) => rule.restDays.includes(day.value)).map((day) => day.label);
  return [
    `하루 ${String(rule.dailyGoal)}문제`,
    `하루 기준 시각 ${rule.dayBoundary}, 유예 ${String(rule.graceMinutes)}분`,
    restDays.length === 0 ? '쉬는 요일 없음' : `쉬는 요일 ${restDays.join('·')}`,
    penaltyText(rule),
    ...fineAmountLines(rule),
    `기수당 면제권 ${String(rule.exemptionsPerSeason)}개`,
    rule.selfReportMode === 'IMMEDIATE' ? '수동 인증은 바로 인정' : '수동 인증은 방장 승인 필요',
    `기수 ${String(rule.seasonLengthDays)}일`,
  ];
}

/** 규칙 버전의 항목 전체 (버전 id·적용 시작일 뺌). 상세의 규칙 버전과 설정 폼 값이 같은 모양이다. */
type FullRule = Omit<Schemas['RuleResponse'], 'id' | 'effectiveFrom'>;

/** 알림 시각 한 줄. 공개 초대 미리보기에는 알림 시각이 없어 ruleLines에 넣지 않았다 (S05 PR 판단 기록). */
export function reminderLine(rule: Pick<FullRule, 'reminderOffsetMinutes'>): string {
  return `마감 ${String(rule.reminderOffsetMinutes)}분 전에 아직 못 푼 사람에게 알림`;
}

/** 바뀐 항목이 언제부터 적용되는지 (R2). */
export type ApplyFrom = 'NEXT_DAY' | 'NEXT_SEASON';

export interface RuleChange {
  from: ApplyFrom;
  text: string;
}

function restDaysText(rule: Pick<FullRule, 'restDays'>): string {
  const labels = DAYS_OF_WEEK.filter((day) => rule.restDays.includes(day.value)).map((day) => day.label);
  return labels.length === 0 ? '없음' : labels.join('·');
}

function selfReportText(mode: FullRule['selfReportMode']): string {
  return mode === 'IMMEDIATE' ? '바로 인정' : '방장 승인 필요';
}

function showFineAmountText(rule: Pick<FullRule, 'showFineAmount'>): string {
  return rule.showFineAmount ? '표시함' : '표시 안 함';
}

/**
 * 두 규칙 버전 사이에 바뀐 항목. R2의 순서(다음 스터디 일부터 → 다음 기수부터)로 준다.
 * - 다음 스터디 일부터: 하루 목표, 유예, 쉬는 요일, 알림 시각, 수동 인증 방식, 공유 카드 벌금 금액 표시 (S21)
 * - 다음 기수부터: 하루 기준 시각, 기수 길이, 기수당 면제권, 벌금(방식·금액)
 */
export function ruleChanges(before: FullRule, after: FullRule): RuleChange[] {
  const changes: RuleChange[] = [];
  const add = (from: ApplyFrom, changed: boolean, text: string) => {
    if (changed) changes.push({ from, text });
  };
  add('NEXT_DAY', before.dailyGoal !== after.dailyGoal, `하루 목표 ${String(before.dailyGoal)}문제 → ${String(after.dailyGoal)}문제`);
  add('NEXT_DAY', before.graceMinutes !== after.graceMinutes, `유예 ${String(before.graceMinutes)}분 → ${String(after.graceMinutes)}분`);
  add('NEXT_DAY', restDaysText(before) !== restDaysText(after), `쉬는 요일 ${restDaysText(before)} → ${restDaysText(after)}`);
  add(
    'NEXT_DAY',
    before.reminderOffsetMinutes !== after.reminderOffsetMinutes,
    `알림 시각 마감 ${String(before.reminderOffsetMinutes)}분 전 → ${String(after.reminderOffsetMinutes)}분 전`,
  );
  add(
    'NEXT_DAY',
    before.selfReportMode !== after.selfReportMode,
    `수동 인증 ${selfReportText(before.selfReportMode)} → ${selfReportText(after.selfReportMode)}`,
  );
  add(
    'NEXT_DAY',
    before.showFineAmount !== after.showFineAmount,
    `공유 카드 벌금 금액 ${showFineAmountText(before)} → ${showFineAmountText(after)}`,
  );
  add('NEXT_SEASON', before.dayBoundary !== after.dayBoundary, `하루 기준 시각 ${before.dayBoundary} → ${after.dayBoundary}`);
  add('NEXT_SEASON', before.seasonLengthDays !== after.seasonLengthDays, `기수 ${String(before.seasonLengthDays)}일 → ${String(after.seasonLengthDays)}일`);
  add(
    'NEXT_SEASON',
    before.exemptionsPerSeason !== after.exemptionsPerSeason,
    `기수당 면제권 ${String(before.exemptionsPerSeason)}개 → ${String(after.exemptionsPerSeason)}개`,
  );
  add('NEXT_SEASON', penaltyText(before) !== penaltyText(after), `${penaltyText(before)} → ${penaltyText(after)}`);
  return changes;
}

function minutesOf(clock: string): number {
  const [hours = 0, minutes = 0] = clock.split(':').map(Number);
  return hours * 60 + minutes;
}

/**
 * 하루 기준 시각이 바뀌는 날 그 하루의 길이 (R2: 지난 날은 옛 기준 시각에 끝나고, 새 규칙의 첫날은 거기서 시작해 새 기준 시각에 끝나요).
 * 기준 시각 범위가 00:00~06:00이라 18~30시간이다. 바뀌지 않으면 null.
 */
export function firstDayLengthText(before: Pick<FullRule, 'dayBoundary'>, after: Pick<FullRule, 'dayBoundary'>): string | null {
  if (before.dayBoundary === after.dayBoundary) {
    return null;
  }
  const total = 24 * 60 + minutesOf(after.dayBoundary) - minutesOf(before.dayBoundary);
  const hours = Math.floor(total / 60);
  const minutes = total % 60;
  return minutes === 0 ? `${String(hours)}시간` : `${String(hours)}시간 ${String(minutes)}분`;
}
