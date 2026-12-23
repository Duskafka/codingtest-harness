import type { Schemas } from '../api/client';
import { formatDayClock, timeZoneNote } from './ruleText';

export type Tone = 'good' | 'warn' | 'bad' | 'neutral';

export interface MyDay {
  /** 상태 이름 (완료·남음·면제권 사용·쉬는 날·성공·실패…) */
  label: string;
  tone: Tone;
  /** 센 수/하루 목표. 판정하지 않는 날·면제면 없음 */
  progress: string | undefined;
  /** 아직 남았으면 마감 시각(그날이 끝나는 시각). 스터디 날짜의 0시부터 센 "24:00" 꼴이다 */
  deadline: string | undefined;
  /** 마감을 보일 때 스터디 시간대가 한국 시간이 아니면 그 시간대 안내 */
  timeZoneNote: string | undefined;
}

/** 서버가 최근 풀이를 자르는 개수 (서버의 `StudyDayStatusService.RECENT_SOLVES_LIMIT`, S10 PR 판단 기록). */
const RECENT_SOLVES_LIMIT = 50;

/**
 * 그날 센 수가 최근 풀이보다 많은지. 최근 풀이가 잘렸거나, 계정을 삭제한 멤버의 센 수만 남은 날이다 (계정 삭제는 풀이를 지우고 센 수는
 * 남긴다, security.md 9.8).
 */
export function hasMoreSolves(day: Pick<Schemas['StudyDayStatusResponse'], 'members' | 'recentSolves'>): boolean {
  return day.members.reduce((sum, member) => sum + member.solvedCount, 0) > day.recentSolves.length;
}

/** 최근 풀이가 잘려서 빠진 풀이가 있는지. */
export function recentSolvesCut(day: Pick<Schemas['StudyDayStatusResponse'], 'members' | 'recentSolves'>): boolean {
  return day.recentSolves.length >= RECENT_SOLVES_LIMIT && hasMoreSolves(day);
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

/** 판정 결과의 이름. 기록(화면 13)의 달력도 쓴다. */
export function resultLabel(result: NonNullable<DayState['result']>): DayLabel {
  return RESULT_LABELS[result];
}

/**
 * 멤버 일의 상태 이름. 판정 결과가 있으면 상태보다 먼저 보여 준다 (S10 응답 설명: result가 있으면 status보다 먼저).
 * 내 스터디(화면 2)의 오늘 내 상태와 오늘 현황(화면 6)의 멤버 줄이 함께 쓴다.
 */
export function dayStatusLabel(day: DayState): DayLabel {
  if (day.result != null) {
    return resultLabel(day.result);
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
 * 마감은 아직 남았을 때만, 화면 6·공유 카드와 같은 표기로 보여 준다: 스터디 시간대에서 그 스터디 일 날짜의 0시부터 센 시각
 * (product.md 2.6 마감 표기, 사람이 정함 2026-12-12 "24:00으로 통일"). 시간대는 목록 한 줄의 `timezone`이다.
 * 한국 시간이 아닌 스터디만 시간대를 덧붙인다. 카드마다 같은 문장이 되풀이되지 않게 한다 (판단 기록).
 */
export function describeMyDay(today: Schemas['MyTodayResponse'], timeZone: string): MyDay {
  const { label, tone, counted } = dayStatusLabel(today);
  const remaining = today.result == null && today.status === 'REMAINING';
  return {
    label,
    tone,
    progress: counted ? progressText(today.solvedCount, today.dailyGoal) : undefined,
    deadline: remaining ? formatDayClock(today.endsAt, today.studyDay, timeZone) : undefined,
    timeZoneNote: remaining && timeZone !== SEOUL ? timeZoneNote(timeZone) : undefined,
  };
}

/** 화면이 시간대를 따로 알리지 않는 스터디 시간대 (스터디 만들기 기본값, product.md 2.6). */
const SEOUL = 'Asia/Seoul';
