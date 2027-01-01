import { describe, expect, it } from 'vitest';
import { dayMember, studyDetail } from '../test/fixtures';
import { dayMark, isRestDay, weekDates } from './week';

const mark = (overrides: Parameters<typeof dayMember>[2]) => dayMark(dayMember(7, 'octo-member', overrides), 2);

describe('출석부 칸', () => {
  it('어느 요일이든 그 주 월요일부터 일요일까지 일곱 날을 준다', () => {
    const week = ['2026-12-28', '2026-12-29', '2026-12-30', '2026-12-31', '2027-01-01', '2027-01-02', '2027-01-03'];
    expect(weekDates('2026-12-28')).toEqual(week);
    expect(weekDates('2027-01-01')).toEqual(week);
    expect(weekDates('2027-01-03')).toEqual(week);
  });

  it('판정 결과가 있으면 지금 상태보다 결과로 찍는다', () => {
    expect(mark({ status: 'REMAINING', solvedCount: 1, result: 'FAIL' })).toEqual({ kind: 'fail', count: null, label: '실패' });
    expect(mark({ status: 'DONE', result: 'SUCCESS' }).kind).toBe('done');
    expect(mark({ result: 'EXEMPT_REST' })).toEqual({ kind: 'rest', count: null, label: '쉬는 날' });
    expect(mark({ result: 'EXEMPT_TICKET' })).toEqual({ kind: 'ticket', count: null, label: '면제권 사용' });
  });

  it('판정 전이면 완료는 도장, 남음은 센 수, 하나도 못 풀었으면 빈칸이다', () => {
    expect(mark({ status: 'DONE', solvedCount: 2 }).kind).toBe('done');
    expect(mark({ solvedCount: 1 })).toEqual({ kind: null, count: '1/2', label: '남음, 1/2문제' });
    expect(mark({ solvedCount: 0 })).toEqual({ kind: null, count: null, label: '남음, 0/2문제' });
    expect(mark({ status: 'EXEMPT', exemptReason: 'REST_DAY' }).kind).toBe('rest');
    expect(mark({ status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true }).kind).toBe('ticket');
    expect(mark({ status: 'NOT_JUDGED' })).toEqual({ kind: 'skip', count: null, label: '판정하지 않는 날' });
  });

  it('앞으로의 쉬는 날은 그날 적용되는 규칙으로, 기수 안에서만 본다 (R2)', () => {
    const base = studyDetail(1, '알고리즘 아침반');
    const rule = { ...base.rule, effectiveFrom: '2026-12-07', restDays: ['SUNDAY' as const] };
    const study = {
      ...base,
      season: { ...base.season, startDay: '2026-12-07', endDay: '2026-12-27' },
      rule,
      upcomingRules: [{ ...rule, id: 502, effectiveFrom: '2026-12-13', restDays: ['SATURDAY' as const] }],
    };
    expect(isRestDay({ ...study, upcomingRules: [] }, '2026-12-13')).toBe(true);
    expect(isRestDay(study, '2026-12-12')).toBe(false);
    expect(isRestDay(study, '2026-12-13')).toBe(false);
    expect(isRestDay(study, '2026-12-19')).toBe(true);
    expect(isRestDay(study, '2026-12-06')).toBe(false);
    expect(isRestDay({ ...study, upcomingRules: [] }, '2027-01-03')).toBe(false);
    expect(isRestDay({ ...study, closingDay: '2026-12-18' }, '2026-12-19')).toBe(false);
  });
});
