import { useQueries, useQuery } from '@tanstack/react-query';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import { dayStatusLabel, progressText, resultLabel, type DayState } from './myDay';
import { studyDateQuery, studyTodayQuery } from './queries';
import { addDays, DAYS_OF_WEEK } from './ruleText';

type Day = Schemas['StudyDayStatusResponse'];
type Member = Schemas['MemberResponse'];
type Study = Pick<Schemas['StudyDetailResponse'], 'id' | 'firstStudyDay' | 'rule' | 'upcomingRules' | 'season' | 'closingDay'>;

/** 출석부 칸에 찍는 것: 성공 도장, 실패(✕), 면제권 도장, 쉬는 날 빗금, 판정하지 않는 날. */
export type MarkKind = 'done' | 'fail' | 'ticket' | 'rest' | 'skip';

/** 한 멤버의 하루 칸. 도장이 없으면 글자(count)만 있거나 비어 있다. */
export interface DayMark {
  kind: MarkKind | null;
  /** 아직 채우지 못한 날의 센 수 ("1/2"). 하나도 못 풀었으면 빈칸으로 둔다 */
  count: string | null;
  label: string;
}

/** 출석부의 한 열. */
export interface WeekDay {
  date: string;
  /** 요일 한 글자 */
  weekday: string;
  /** 지금 화면이 보여 주는 날 */
  shown: boolean;
  /** 그날 상세를 열 수 있는 지난 날 */
  past: boolean;
  today: boolean;
  /** 아직 오지 않은 쉬는 날 */
  restAhead: boolean;
  /** 그날의 현황. 오지 않은 날, 스터디를 만들기 전 날, 받는 중이거나 받지 못한 날은 없다 */
  day: Day | undefined;
  failed: boolean;
}

const RESULT_MARKS: Record<NonNullable<DayState['result']>, MarkKind> = {
  SUCCESS: 'done',
  FAIL: 'fail',
  EXEMPT_REST: 'rest',
  EXEMPT_TICKET: 'ticket',
};

/** 판정 결과에 찍는 도장. 기록(화면 13)의 달력도 쓴다. */
export function resultMark(result: NonNullable<DayState['result']>): MarkKind {
  return RESULT_MARKS[result];
}

/** 멤버의 하루를 출석부 칸으로 바꾼다. 상태 이름은 다른 화면과 같다 (dayStatusLabel). */
export function dayMark(member: Member, dailyGoal: number): DayMark {
  if (member.result != null) {
    return { kind: resultMark(member.result), count: null, label: resultLabel(member.result).label };
  }
  const { label } = dayStatusLabel(member);
  switch (member.status) {
    case 'DONE':
      return { kind: 'done', count: null, label };
    case 'EXEMPT':
      return { kind: member.exemptReason === 'REST_DAY' ? 'rest' : 'ticket', count: null, label };
    case 'NOT_JUDGED':
      return { kind: 'skip', count: null, label };
    case 'REMAINING':
      return {
        kind: null,
        count: member.solvedCount > 0 ? `${String(member.solvedCount)}/${String(dailyGoal)}` : null,
        label: `${label}, ${progressText(member.solvedCount, dailyGoal)}`,
      };
  }
}

/** 그날이 든 주의 월요일부터 일요일까지. */
export function weekDates(date: string): string[] {
  const weekday = (new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7;
  return DAYS_OF_WEEK.map((_, index) => addDays(date, index - weekday));
}

/** 아직 오지 않은 날이 쉬는 날인지. 기수 안의 날만 보고, 예정된 규칙이 그날 적용되면 그 규칙의 쉬는 요일로 본다 (R2). */
export function isRestDay(study: Study, date: string): boolean {
  if (date < study.season.startDay || date > study.season.endDay || (study.closingDay != null && date > study.closingDay)) {
    return false;
  }
  const rule = [study.rule, ...study.upcomingRules]
    .filter((one) => one === study.rule || one.effectiveFrom <= date)
    .reduce((latest, one) => (one.effectiveFrom > latest.effectiveFrom ? one : latest));
  const weekday = DAYS_OF_WEEK[weekDates(date).indexOf(date)]?.value;
  return rule.restDays.some((day) => day === weekday);
}

/** 지난 날의 현황은 거의 바뀌지 않아 창으로 돌아올 때마다 다시 받지 않는다 */
const PAST_STALE_MS = 5 * 60_000;

/**
 * 보고 있는 날이 든 한 주. 여러 날을 한 번에 주는 API가 없어 지난 날마다 그날 상세를 받는다(많아야 6번).
 * 서버는 스터디를 만든 날 전과 오지 않은 날에 400을 주니 그런 날은 부르지 않는다. 받지 못한 날은 칸만 비우고 화면은 그대로 둔다.
 */
export function useWeek(study: Study, shownDay: Day): WeekDay[] {
  // 지난 날을 볼 때 오늘 현황을 새로 부르지는 않는다. 앞 화면에서 받아 둔 것이 있을 때만 그 뒤의 날까지 채우고, 없으면 보고 있는 날까지만 채운다
  // 받아 둔 '오늘'이 보고 있는 날보다 앞이면 날이 바뀐 옛 값이라 쓰지 않는다
  const cached = useQuery({ ...studyTodayQuery(study.id), enabled: false }).data;
  const later = cached !== undefined && cached.studyDay > shownDay.studyDay ? cached : undefined;
  // 화면을 연 채 스터디 일 경계를 지났으면 받아 둔 '오늘'도 지난 날이다. 다른 지난 날처럼 그날 상세로 받는다
  const ended = later !== undefined && browser.now() >= Date.parse(later.endsAt);
  const today = shownDay.today ? shownDay : ended ? undefined : later;
  const firstUnknown = ended ? addDays(later.studyDay, 1) : (today?.studyDay ?? shownDay.studyDay);
  const dates = weekDates(shownDay.studyDay);
  const isPast = (date: string) => date >= study.firstStudyDay && date < firstUnknown;
  const past = useQueries({
    queries: dates.map((date) => ({
      ...studyDateQuery(study.id, date),
      enabled: isPast(date) && date !== shownDay.studyDay,
      staleTime: PAST_STALE_MS,
    })),
  });
  return dates.map((date, index) => {
    const weekday = DAYS_OF_WEEK[index];
    const shown = date === shownDay.studyDay;
    const isToday = date === today?.studyDay;
    return {
      date,
      weekday: weekday?.label ?? '',
      shown,
      past: isPast(date),
      today: isToday,
      restAhead: today !== undefined && date > today.studyDay && isRestDay(study, date),
      day: shown ? shownDay : isToday ? today : past[index]?.data,
      failed: !shown && !isToday && past[index]?.isLoadingError === true,
    };
  });
}
