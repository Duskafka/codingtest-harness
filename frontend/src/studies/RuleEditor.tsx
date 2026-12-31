import type { Schemas } from '../api/client';
import { DAYS_OF_WEEK } from './ruleText';

/** 규칙 열한 항목 전체 (R1과 S21의 금액 표시). 만들기(빠지면 기본값)와 규칙 변경(전체를 보냄)이 같은 값을 다룬다. */
export type RuleValues = Required<{ [K in keyof Schemas['RuleRequest']]: NonNullable<Schemas['RuleRequest'][K]> }>;

/** 규칙 마법사 기본값 (domain-rules R1 표). 서버도 빠진 항목을 같은 값으로 채운다. */
export const R1_DEFAULTS: RuleValues = {
  dailyGoal: 1,
  dayBoundary: '00:00',
  graceMinutes: 30,
  restDays: [],
  penaltyType: 'NONE',
  fineAmount: 1000,
  exemptionsPerSeason: 4,
  reminderOffsetMinutes: 120,
  selfReportMode: 'IMMEDIATE',
  seasonLengthDays: 28,
  showFineAmount: false,
};

/** 스터디 상세의 규칙 버전에서 폼 값만 꺼낸다 (버전 id·적용 시작일 뺌). */
export function ruleValuesOf(rule: Schemas['RuleResponse']): RuleValues {
  return {
    dailyGoal: rule.dailyGoal,
    dayBoundary: rule.dayBoundary,
    graceMinutes: rule.graceMinutes,
    restDays: [...rule.restDays],
    penaltyType: rule.penaltyType,
    fineAmount: rule.fineAmount,
    exemptionsPerSeason: rule.exemptionsPerSeason,
    reminderOffsetMinutes: rule.reminderOffsetMinutes,
    selfReportMode: rule.selfReportMode,
    seasonLengthDays: rule.seasonLengthDays,
    showFineAmount: rule.showFineAmount,
  };
}

function NumberField({
  id,
  label,
  value,
  min,
  max,
  onChange,
}: {
  id: string;
  label: string;
  value: number;
  min: number;
  max: number;
  onChange: (value: number) => void;
}) {
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <input
        id={id}
        type="number"
        inputMode="numeric"
        min={min}
        max={max}
        value={value}
        onChange={(event) => {
          onChange(Number(event.target.value));
        }}
      />
      <p className="hint">
        {String(min)}~{String(max)}
      </p>
    </div>
  );
}

/**
 * R1 항목과 범위. 범위 밖은 서버가 400으로 거절하고 그 안내를 보여 준다.
 * 스터디 만들기(화면 3)와 스터디 설정(화면 9)이 함께 쓴다.
 *
 * 수동 인증 '승인 필요'는 승인 기능이 없어 새로 고를 수 없다 (결정 제안서 025). 저장된 규칙이 이미 '승인 필요'일 때만 칸을 보여 '바로
 * 인정'으로 바꾸게 한다.
 */
export function RuleEditor({
  rule,
  update,
  savedSelfReportMode = 'IMMEDIATE',
}: {
  rule: RuleValues;
  /** 폼을 채운 저장된 규칙의 수동 인증 방식. 새 스터디는 '바로 인정'이다. */
  savedSelfReportMode?: RuleValues['selfReportMode'];
  update: <K extends keyof RuleValues>(key: K, value: RuleValues[K]) => void;
}) {
  return (
    <div className="rule-fields">
      <NumberField id="daily-goal" label="하루 목표 문제 수" value={rule.dailyGoal} min={1} max={5} onChange={(v) => { update('dailyGoal', v); }} />
      <div className="field">
        <label htmlFor="day-boundary">하루 기준 시각</label>
        <input
          id="day-boundary"
          type="time"
          min="00:00"
          max="06:00"
          step={60}
          value={rule.dayBoundary}
          onChange={(event) => {
            update('dayBoundary', event.target.value);
          }}
        />
        <p className="hint">00:00~06:00. 이 시각에 하루가 바뀌어요.</p>
      </div>
      <NumberField id="grace" label="유예(분)" value={rule.graceMinutes} min={0} max={120} onChange={(v) => { update('graceMinutes', v); }} />
      <fieldset className="field">
        <legend>쉬는 요일</legend>
        <div className="choice-row">
          {DAYS_OF_WEEK.map((day) => (
            <label key={day.value}>
              <input
                type="checkbox"
                checked={rule.restDays.includes(day.value)}
                onChange={(event) => {
                  const chosen = event.target.checked
                    ? [...rule.restDays, day.value]
                    : rule.restDays.filter((value) => value !== day.value);
                  update(
                    'restDays',
                    DAYS_OF_WEEK.map((d) => d.value).filter((value) => chosen.includes(value)),
                  );
                }}
              />{' '}
              {day.label}
            </label>
          ))}
        </div>
      </fieldset>
      <div className="field">
        <label htmlFor="penalty-type">벌금 방식</label>
        <select
          id="penalty-type"
          value={rule.penaltyType}
          onChange={(event) => {
            update('penaltyType', event.target.value as RuleValues['penaltyType']);
          }}
        >
          <option value="NONE">없음</option>
          <option value="FINE">벌금</option>
          <option value="DEPOSIT_REFUND">보증금 환급</option>
        </select>
        <p className="hint">서비스는 돈을 받거나 보내지 않아요. 미인증 횟수와 금액만 보여 줘요.</p>
      </div>
      {rule.penaltyType === 'NONE' ? null : (
        <NumberField id="fine-amount" label="실패 한 번의 금액(원)" value={rule.fineAmount} min={0} max={10000} onChange={(v) => { update('fineAmount', v); }} />
      )}
      <div className="field">
        <div className="choice-row">
          <label>
            <input
              type="checkbox"
              checked={rule.showFineAmount}
              onChange={(event) => {
                update('showFineAmount', event.target.checked);
              }}
            />{' '}
            공유 카드 벌금 금액 표시
          </label>
        </div>
        <p className="hint">켜면 카카오톡·디스코드로 보내는 카드에 벌금과 멤버별 금액이 보여요. 꺼도 이름은 보여요.</p>
      </div>
      <NumberField id="exemptions" label="기수당 면제권" value={rule.exemptionsPerSeason} min={0} max={10} onChange={(v) => { update('exemptionsPerSeason', v); }} />
      <NumberField
        id="reminder"
        label="알림 시각(마감 몇 분 전)"
        value={rule.reminderOffsetMinutes}
        min={30}
        max={360}
        onChange={(v) => { update('reminderOffsetMinutes', v); }}
      />
      {savedSelfReportMode === 'APPROVAL_REQUIRED' ? (
        <div className="field">
          <label htmlFor="self-report-mode">수동 인증 방식</label>
          <select
            id="self-report-mode"
            value={rule.selfReportMode}
            onChange={(event) => {
              update('selfReportMode', event.target.value as RuleValues['selfReportMode']);
            }}
          >
            <option value="IMMEDIATE">바로 인정</option>
            <option value="APPROVAL_REQUIRED">승인 필요</option>
          </select>
          <p className="hint">승인 기능이 아직 없어 &apos;승인 필요&apos;에서는 수동 인증을 받지 않아요. &apos;바로 인정&apos;으로 바꿔 주세요.</p>
        </div>
      ) : null}
      <NumberField id="season-length" label="기수 길이(일)" value={rule.seasonLengthDays} min={7} max={56} onChange={(v) => { update('seasonLengthDays', v); }} />
    </div>
  );
}
