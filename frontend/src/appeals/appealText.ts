import type { Schemas } from '../api/client';
import { nameOf } from '../ledger/amounts';
import { problemTitle } from '../solves/solveText';
import type { Tone } from '../studies/myDay';
import { formatStudyDay } from '../studies/ruleText';

export type Appeal = Schemas['AppealResponse'];
type Outcome = NonNullable<Appeal['resultBefore']>;

/** 판정한 뒤 이의를 신청할 수 있는 시간: 72시간 (R7, R11). 서버도 같은 기한으로 거절한다. */
const FILING_MS = 72 * 60 * 60 * 1000;

/** 이의함 주소. 날짜만 주면 그날 내 판정의 정정, 수동 인증까지 주면 반대가 채워진다. */
export function appealsPath(studyId: number, target?: { day: string; reportId?: number }): string {
  const base = `/studies/${String(studyId)}/appeals`;
  if (target === undefined) {
    return base;
  }
  return `${base}?day=${target.day}${target.reportId === undefined ? '' : `&report=${String(target.reportId)}`}`;
}

/** 신청 기한이 끝나는 시각. 판정하지 않았으면 기한이 없어 null이다. 반대가 인정돼 실패로 바뀐 날의 정정은 `useCorrectionDeadline`으로 받는다. */
export function filingDeadline(judgedAt: string | null | undefined): string | null {
  return judgedAt == null ? null : new Date(Date.parse(judgedAt) + FILING_MS).toISOString();
}

/**
 * 이 결정으로 내 판정이 실패로 바뀌었으면 정정을 신청할 수 있는 기한이다: 결정 + 72시간 (사람이 정함 2026-12-22 "바뀐 때부터 3일").
 * 바뀐 것이 없거나 남의 것이면 null이다.
 */
export function correctionDeadlineAfter(appeal: Appeal, meId: number | undefined): string | null {
  const failed = appeal.type === 'SELF_REPORT_OBJECTION' && appeal.resultAfter === 'FAIL' && appeal.resultBefore !== 'FAIL';
  return failed && appeal.target.userId === meId ? filingDeadline(appeal.decidedAt) : null;
}

/** 시각이 지났는지. 끝 시각이 되면 지난 것이다 (서버와 같음). */
export function isPast(instant: string, now: number): boolean {
  return now >= Date.parse(instant);
}

export const APPEAL_STATUS: Record<Appeal['status'], { label: string; tone: Tone }> = {
  OPEN: { label: '결정 대기', tone: 'warn' },
  ACCEPTED: { label: '인정', tone: 'good' },
  REJECTED: { label: '기각', tone: 'neutral' },
  EXPIRED: { label: '결정 없이 끝남', tone: 'neutral' },
};

const OUTCOME: Record<Outcome, string> = {
  SUCCESS: '성공',
  FAIL: '실패',
  EXEMPT_REST: '쉬는 날',
  EXEMPT_TICKET: '면제권 사용',
};

/** "octo-friend · 12월 11일 판정 정정", "octo-target · 12월 11일 백준 1000 수동 인증 반대". */
export function appealTitle(appeal: Appeal): string {
  const who = `${nameOf(appeal.target)} · ${formatStudyDay(appeal.studyDay)}`;
  if (appeal.type === 'JUDGMENT') {
    return `${who} 판정 정정`;
  }
  const report = appeal.selfReport;
  return report == null ? `${who} 수동 인증 반대` : `${who} ${problemTitle(report.platform, report.problemNo, null)} 수동 인증 반대`;
}

/** 끝난 이의가 무엇을 바꿨는지. 결정을 기다리면 null이다. */
export function resultText(appeal: Appeal): string | null {
  switch (appeal.status) {
    case 'OPEN':
      return null;
    case 'REJECTED':
    case 'EXPIRED':
      return '판정은 그대로예요.';
    case 'ACCEPTED':
      return acceptedText(appeal);
  }
}

function acceptedText({ type, resultBefore: before, resultAfter: after, replaced }: Appeal): string {
  if (type === 'JUDGMENT') {
    if (before == null || after == null) {
      return '판정은 그대로예요.';
    }
    return before === after
      ? `결정하기 전에 이미 고쳐져서 판정은 ${OUTCOME[after]} 그대로예요.`
      : `판정을 ${OUTCOME[before]}에서 ${toward(OUTCOME[after])} 고쳤어요.`;
  }
  if (replaced) {
    const kept = '같은 문제를 GitHub으로도 풀어서 그 풀이로 대신 셌어요.';
    return after == null ? kept : `${kept} 판정은 ${OUTCOME[after]} 그대로예요.`;
  }
  if (before == null || after == null) {
    // 판정 전에 인정했거나, 결정하기 전에 본인이 철회했다. 어느 쪽이든 이 결정으로 고친 판정은 없다
    return '수동 인증을 뺐어요. 이미 난 판정은 바꾸지 않았어요.';
  }
  return before === after
    ? `수동 인증을 뺐어요. 판정은 ${OUTCOME[after]} 그대로예요.`
    : `수동 인증을 빼고 판정을 ${OUTCOME[before]}에서 ${toward(OUTCOME[after])} 고쳤어요.`;
}

/** '실패로', '면제권 사용으로': 받침이 있으면 '으로' ('ㄹ'로 끝나는 결과 이름은 없다). */
function toward(word: string): string {
  const jongseong = ((word.codePointAt(word.length - 1) ?? 0) - 0xac00) % 28;
  return `${word}${jongseong === 0 ? '로' : '으로'}`;
}
