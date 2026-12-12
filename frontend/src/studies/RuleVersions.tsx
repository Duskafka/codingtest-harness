import type { Schemas } from '../api/client';
import { firstDayLengthText, formatStudyDay, reminderLine, ruleChanges, ruleLines, type ApplyFrom } from './ruleText';

type Study = Schemas['StudyDetailResponse'];
type RuleVersion = Schemas['RuleResponse'];

export const APPLY_FROM_LABEL: Record<ApplyFrom, string> = {
  NEXT_DAY: '다음 스터디 일부터',
  NEXT_SEASON: '다음 기수부터',
};

/** 마지막 규칙 버전: 예정된 변경이 있으면 마지막 예정 버전, 없으면 지금 규칙 (api.md 4.4 '규칙 변경'의 basedOnRuleId). */
export function latestRule(study: Study): RuleVersion {
  return study.upcomingRules.at(-1) ?? study.rule;
}

/**
 * 1기가 시작하기 전인지. 서버는 오늘 스터디 일이 1기 시작일보다 앞이면 모든 항목을 1기 시작일부터 바꾸고, 그 버전이 첫 버전이 되어
 * 예정된 변경 없이 지금 규칙이 된다 (R2, api.md 4.4 '규칙 변경'). 화면은 오늘 스터디 일을 모르니 기수 상태로 본다.
 */
export function beforeFirstSeason(study: Study): boolean {
  return study.season.seq === 1 && study.season.status === 'SCHEDULED';
}

/** '1기 시작일(12월 7일)부터' */
export function firstSeasonFromLabel(study: Study): string {
  return `1기 시작일(${formatStudyDay(study.season.startDay)})부터`;
}

/** 규칙 요약 (R1 항목과 알림 시각). */
export function RuleSummary({ rule }: { rule: RuleVersion }) {
  return (
    <ul className="rule-lines">
      {ruleLines(rule).map((line) => (
        <li key={line}>{line}</li>
      ))}
      <li>{reminderLine(rule)}</li>
    </ul>
  );
}

/** 규칙을 바꾸면 언제부터 적용되는지 (R2, S16 만들 것 2-5). 상세와 설정이 같은 문장을 쓴다. */
export function RuleApplyNote() {
  return (
    <div className="rule-apply-note muted">
      <p>
        규칙을 바꾸면 하루 목표·유예·쉬는 요일·알림 시각·수동 인증 방식은 다음 스터디 일부터, 하루 기준 시각·기수 길이·기수당
        면제권·벌금은 다음 기수부터 바뀌어요. 지난 날의 판정은 바뀌지 않아요.
      </p>
      <p>1기가 시작하기 전에 바꾸면 모든 항목이 1기 시작일부터 바뀌어요.</p>
      <p>하루 기준 시각이 바뀌면 새 기준 시각이 적용되는 첫날의 길이가 달라져요(18~30시간).</p>
    </div>
  );
}

/**
 * 예정된 규칙 변경 (스터디 상세의 upcomingRules, 적용 시작일 순서). 버전마다 적용 시작일과 앞 버전에서 바뀐 항목을 보여 준다.
 * 하루 기준 시각이 바뀌면 그날의 길이를 알린다 (R2).
 */
export function UpcomingRules({ study }: { study: Study }) {
  if (study.upcomingRules.length === 0) {
    return <p className="muted">예정된 규칙 변경이 없어요.</p>;
  }
  return (
    <div className="upcoming">
      {study.upcomingRules.map((version, index) => {
        const before = index === 0 ? study.rule : (study.upcomingRules[index - 1] ?? study.rule);
        const changes = ruleChanges(before, version);
        const firstDay = firstDayLengthText(before, version);
        return (
          <div key={version.id}>
            <p className="upcoming-from">{formatStudyDay(version.effectiveFrom)}부터</p>
            {changes.length === 0 ? (
              <p className="muted">{index === 0 ? '지금 규칙과 같아요.' : '앞 버전과 같아요.'}</p>
            ) : (
              <ul className="rule-lines">
                {changes.map((change) => (
                  <li key={change.text}>{change.text}</li>
                ))}
              </ul>
            )}
            {firstDay !== null ? (
              <p className="hint">{`하루 기준 시각이 바뀌어 ${formatStudyDay(version.effectiveFrom)} 하루는 ${firstDay}이에요.`}</p>
            ) : null}
          </div>
        );
      })}
    </div>
  );
}
