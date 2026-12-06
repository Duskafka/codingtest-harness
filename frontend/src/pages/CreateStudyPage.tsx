import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type SyntheticEvent } from 'react';
import { Link } from 'react-router';
import { api, LOGIN_URL, unwrap, type Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { invitePath } from '../invite/pendingInvite';
import { DAYS_OF_WEEK, formatInstant, formatStudyDay, ruleLines } from '../studies/ruleText';
import { RECEIVED_INFO } from './LandingPage';
import { myStudiesQueryKey } from './MyStudiesPage';

type RuleRequest = Required<{ [K in keyof Schemas['RuleRequest']]: NonNullable<Schemas['RuleRequest'][K]> }>;
type Mode = Schemas['CreateStudyRequest']['mode'];

/** 규칙 마법사 기본값 (domain-rules R1 표). 서버도 빠진 항목을 같은 값으로 채운다. */
const R1_DEFAULTS: RuleRequest = {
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
};

const STUDY_NAME_MAX = 50;

/**
 * 스터디 만들기 (화면 3, product.md 2.6): 모드, 목표, 하루 기준 시각, 유예, 쉬는 요일, 벌금 방식, 면제권, 알림 시각, 시작일.
 * 기본값만으로 1분 안에 끝나게 이름·모드·시작일만 보이고 규칙은 '규칙 바꾸기'를 펼쳐 고친다 (사람이 정함 2026-12-06).
 * 시간대는 서버 기본(Asia/Seoul)이고 만든 뒤 바꾸지 않는다 (5.1).
 */
export function CreateStudyPage() {
  const me = useMe();
  if (me.isPending) {
    return <Loading />;
  }
  if (!me.data) {
    return (
      <section className="page">
        <h1>스터디 만들기</h1>
        <p>스터디를 만들려면 먼저 로그인해요.</p>
        <p>
          <a className="button button-primary" href={LOGIN_URL}>
            GitHub로 로그인
          </a>
        </p>
        <p className="landing-consent">
          받는 정보: {RECEIVED_INFO}뿐이에요. <Link to="/privacy">개인정보처리방침</Link>
        </p>
      </section>
    );
  }
  return <CreateStudy />;
}

function CreateStudy() {
  const [name, setName] = useState('');
  const [mode, setMode] = useState<Mode>('GROUP');
  const [startDate, setStartDate] = useState('');
  const [rule, setRule] = useState<RuleRequest>(R1_DEFAULTS);
  const [nameError, setNameError] = useState(false);
  const queryClient = useQueryClient();
  const create = useMutation({
    mutationFn: async (body: Schemas['CreateStudyRequest']) => unwrap(await api.POST('/api/studies', { body })),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
  });

  if (create.isSuccess) {
    return <Created study={create.data} />;
  }

  const update = <K extends keyof RuleRequest>(key: K, value: RuleRequest[K]) => {
    setRule((current) => ({ ...current, [key]: value }));
  };
  const submit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = name.trim();
    if (trimmed === '') {
      setNameError(true);
      return;
    }
    setNameError(false);
    create.mutate({ name: trimmed, mode, ...(startDate === '' ? {} : { startDate }), rule });
  };

  return (
    <section className="page">
      <h1>스터디 만들기</h1>
      <form className="form" onSubmit={submit} noValidate>
        <div className="field">
          <label htmlFor="study-name">스터디 이름</label>
          <input
            id="study-name"
            value={name}
            maxLength={STUDY_NAME_MAX}
            onChange={(event) => {
              setName(event.target.value);
            }}
          />
        </div>
        <fieldset className="field">
          <legend>모드</legend>
          <div className="choice-row">
            <label>
              <input type="radio" name="mode" checked={mode === 'GROUP'} onChange={() => { setMode('GROUP'); }} /> 그룹
            </label>
            <label>
              <input type="radio" name="mode" checked={mode === 'SOLO'} onChange={() => { setMode('SOLO'); }} /> 혼자
            </label>
          </div>
        </fieldset>
        <div className="field">
          <label htmlFor="start-date">시작일 (비우면 다음 스터디 일부터)</label>
          <input
            id="start-date"
            type="date"
            value={startDate}
            onChange={(event) => {
              setStartDate(event.target.value);
            }}
          />
          <p className="hint">다음 스터디 일부터 30일 안에서 고를 수 있어요. 시각은 한국 시간 기준이에요.</p>
        </div>
        <div className="field">
          <p className="field-title">규칙</p>
          <ul className="rule-lines">
            {ruleLines(rule).map((line) => (
              <li key={line}>{line}</li>
            ))}
            <li>마감 {String(rule.reminderOffsetMinutes)}분 전에 아직 못 푼 사람에게 알림</li>
          </ul>
        </div>
        <details className="rule-editor">
          <summary>규칙 바꾸기</summary>
          <RuleEditor rule={rule} update={update} />
        </details>
        {nameError ? (
          <p className="notice notice-error" role="alert">
            스터디 이름을 적어 주세요.
          </p>
        ) : null}
        {create.isError ? <ErrorNotice error={create.error} fallback="스터디를 만들지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
        <button type="submit" className="button button-primary button-large" disabled={create.isPending}>
          스터디 만들기
        </button>
      </form>
    </section>
  );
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

/** R1 항목과 범위. 범위 밖은 서버가 400으로 거절하고 그 안내를 보여 준다. */
function RuleEditor({
  rule,
  update,
}: {
  rule: RuleRequest;
  update: <K extends keyof RuleRequest>(key: K, value: RuleRequest[K]) => void;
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
            update('penaltyType', event.target.value as RuleRequest['penaltyType']);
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
      <NumberField id="exemptions" label="기수당 면제권" value={rule.exemptionsPerSeason} min={0} max={10} onChange={(v) => { update('exemptionsPerSeason', v); }} />
      <NumberField
        id="reminder"
        label="알림 시각(마감 몇 분 전)"
        value={rule.reminderOffsetMinutes}
        min={30}
        max={360}
        onChange={(v) => { update('reminderOffsetMinutes', v); }}
      />
      <div className="field">
        <label htmlFor="self-report-mode">수동 인증 방식</label>
        <select
          id="self-report-mode"
          value={rule.selfReportMode}
          onChange={(event) => {
            update('selfReportMode', event.target.value as RuleRequest['selfReportMode']);
          }}
        >
          <option value="IMMEDIATE">바로 인정</option>
          <option value="APPROVAL_REQUIRED">승인 필요</option>
        </select>
        <p className="hint">승인 필요 스터디는 아직 수동 인증을 받지 않아요.</p>
      </div>
      <NumberField id="season-length" label="기수 길이(일)" value={rule.seasonLengthDays} min={7} max={56} onChange={(v) => { update('seasonLengthDays', v); }} />
    </div>
  );
}

/** 만든 뒤. 그룹이면 초대 링크를 만들어 카톡방에 공유하게 한다 (방장 여정 2.5, 사람이 정함 2026-12-06 "만든 직후 화면"). */
function Created({ study }: { study: Schemas['StudyDetailResponse'] }) {
  return (
    <section className="page">
      <h1>스터디를 만들었어요</h1>
      <p>
        {study.name} · {String(study.season.seq)}기 {formatStudyDay(study.season.startDay)} ~ {formatStudyDay(study.season.endDay)}
      </p>
      {study.mode === 'GROUP' ? (
        <InviteLink studyId={study.id} timeZone={study.timezone} />
      ) : (
        <p className="muted">혼자 쓰기 스터디라 초대는 없어요.</p>
      )}
      <p>
        <Link to={`/studies/${String(study.id)}/today`} className="button button-quiet">
          스터디로 가기
        </Link>
      </p>
    </section>
  );
}

function InviteLink({ studyId, timeZone }: { studyId: number; timeZone: string }) {
  const [copied, setCopied] = useState(false);
  const invite = useMutation({
    mutationFn: async () =>
      unwrap(await api.POST('/api/studies/{studyId}/invitations', { params: { path: { studyId } } })),
  });
  if (!invite.isSuccess) {
    return (
      <div className="invite-box">
        <p>초대 링크를 만들어 스터디 카톡방에 공유해요.</p>
        <button
          type="button"
          className="button button-primary"
          onClick={() => {
            invite.mutate();
          }}
          disabled={invite.isPending}
        >
          초대 링크 만들기
        </button>
        {invite.isError ? <ErrorNotice error={invite.error} fallback="초대 링크를 만들지 못했어요. 다시 눌러 주세요." /> : null}
      </div>
    );
  }
  const url = `${window.location.origin}${invitePath(invite.data.token)}`;
  return (
    <div className="invite-box">
      <label htmlFor="invite-url">초대 링크</label>
      <div className="copy-row">
        <input
          id="invite-url"
          readOnly
          value={url}
          onFocus={(event) => {
            event.target.select();
          }}
        />
        <button
          type="button"
          className="button button-quiet"
          onClick={() => {
            // 보안 연결이 아니면 클립보드를 쓸 수 없다. 그때는 칸을 눌러 선택한 뒤 복사한다
            try {
              void navigator.clipboard.writeText(url).then(
                () => {
                  setCopied(true);
                },
                () => {
                  setCopied(false);
                },
              );
            } catch {
              setCopied(false);
            }
          }}
        >
          {copied ? '복사했어요' : '링크 복사'}
        </button>
      </div>
      <p className="hint">
        {formatInstant(invite.data.expiresAt, timeZone)}까지, {String(invite.data.maxUses)}명까지 쓸 수 있어요. 이 링크는 지금만 보여요. 잃어버리면
        새로 만들어요.
      </p>
    </div>
  );
}
