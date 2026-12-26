import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type SyntheticEvent } from 'react';
import { Link } from 'react-router';
import { api, unwrap, type Schemas } from '../api/client';
import { ErrorNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { PushOptIn } from '../push/PushOptIn';
import { useMe } from '../auth/useMe';
import { InviteLink } from '../studies/InviteLink';
import { R1_DEFAULTS, RuleEditor, type RuleValues } from '../studies/RuleEditor';
import { formatStudyDay, ruleLines } from '../studies/ruleText';
import { STUDY_NAME_MAX, studyNameProblem } from '../studies/studyName';
import { myStudiesQueryKey } from './MyStudiesPage';

type Mode = Schemas['CreateStudyRequest']['mode'];

/**
 * 스터디 만들기 (화면 3, product.md 2.6): 모드, 목표, 하루 기준 시각, 유예, 쉬는 요일, 벌금 방식, 면제권, 알림 시각, 시작일.
 * 기본값만으로 1분 안에 끝나게 이름·모드·시작일만 보이고 규칙은 '규칙 바꾸기'를 펼쳐 고친다 (사람이 정함 2026-12-06).
 * 시간대는 서버 기본(Asia/Seoul)이고 만든 뒤 바꾸지 않는다 (5.1).
 */
export function CreateStudyPage() {
  return (
    <RequireLogin title="스터디 만들기" reason="스터디를 만들려면 먼저 로그인해요.">
      <CreateStudy />
    </RequireLogin>
  );
}

/** 금액 표시는 켰을 때만 보낸다. 빠지면 서버가 기본값(끔)으로 둔다 (api.md 4.4 '스터디 만들기'). */
function requestRule({ showFineAmount, ...rule }: RuleValues): Schemas['RuleRequest'] {
  return showFineAmount ? { ...rule, showFineAmount } : rule;
}

function CreateStudy() {
  const [name, setName] = useState('');
  const [mode, setMode] = useState<Mode>('GROUP');
  const [startDate, setStartDate] = useState('');
  const [rule, setRule] = useState<RuleValues>(R1_DEFAULTS);
  const [nameError, setNameError] = useState<string | null>(null);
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

  const update = <K extends keyof RuleValues>(key: K, value: RuleValues[K]) => {
    setRule((current) => ({ ...current, [key]: value }));
  };
  const submit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = name.trim();
    const problem = studyNameProblem(trimmed);
    setNameError(problem);
    if (problem !== null) {
      return;
    }
    create.mutate({ name: trimmed, mode, ...(startDate === '' ? {} : { startDate }), rule: requestRule(rule) });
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
        {nameError !== null ? (
          <p className="notice notice-error" role="alert">
            {nameError}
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

/** 만든 뒤. 그룹이면 초대 링크를 만들어 카톡방에 공유하게 한다 (방장 여정 2.5, 사람이 정함 2026-12-06 "만든 직후 화면"). */
function Created({ study }: { study: Schemas['StudyDetailResponse'] }) {
  const me = useMe();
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
      {/* 방장 여정의 '알림 허용' (2.5). 만든 직후에 묻는다 (사람이 정함 2026-12-14 "가입 완료·만든 직후에 버튼 칸") */}
      {me.data ? <PushOptIn userId={me.data.id} /> : null}
    </section>
  );
}
