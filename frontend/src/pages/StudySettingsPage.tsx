import { useIsMutating, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useCallback, useState, useSyncExternalStore, type SyntheticEvent } from 'react';
import { Link, useParams } from 'react-router';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading, STALE_DETAIL, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { InviteLink } from '../studies/InviteLink';
import { ClosingNotice, closingPhase } from '../studies/closing';
import {
  discordChannelQueryKey,
  createInvitationKey,
  parseStudyId,
  studyDetailQueryKey,
  studyQueryKey,
  useStudyDetail,
  studyTodayQuery,
  useStudyToday,
} from '../studies/queries';
import { RuleEditor, ruleValuesOf, type RuleValues } from '../studies/RuleEditor';
import {
  APPLY_FROM_LABEL,
  firstSeasonFromLabel,
  latestRule,
  needsStudyDayForPhase,
  RuleApplyNote,
  rulePhase,
  UpcomingRules,
  type RulePhase,
} from '../studies/RuleVersions';
import { firstDayLengthText, ruleChanges, timeZoneNote, type ApplyFrom, type RuleChange } from '../studies/ruleText';
import { StudyNotFound } from '../studies/StudyNotFound';
import { STUDY_NAME_MAX, studyNameProblem } from '../studies/studyName';
import { myStudiesQueryKey } from './MyStudiesPage';

type Study = Schemas['StudyDetailResponse'];
type Channel = Schemas['ChannelResponse'];

const TITLE = '스터디 설정';

/** 칸마다 결과 안내 한 줄. */
interface Notice {
  tone: 'good' | 'error';
  text: string;
}

/**
 * 스터디 설정 (화면 9, `/studies/{id}/settings`): 이름, 규칙(다음 스터디 일부터·다음 기수부터 적용 안내), 초대 링크, 디스코드 웹훅,
 * 멤버와 방장 위임·내보내기, 스터디 닫기(S23). 방장만 바꿀 수 있다. 칸마다 따로 불러오고 저장해 한 칸의 실패가 다른 칸을 막지 않는다.
 * 디스코드 꺼짐 알림(DISCORD_DISABLED)이 이 경로를 연다 (product.md 2.6 화면 경로).
 */
export function StudySettingsPage() {
  return (
    <RequireLogin title={TITLE} reason="스터디 설정은 방장만 바꿀 수 있어요. 먼저 로그인해요.">
      <StudySettings />
    </RequireLogin>
  );
}

function StudySettings() {
  const studyId = parseStudyId(useParams().studyId);
  const detail = useStudyDetail(studyId ?? 0, studyId !== null);
  // 방장을 넘기면 이 화면이 방장이 아닌 화면으로 바뀐다. 넘긴 결과는 여기 두어 바뀐 화면에서도 보인다
  const [delegatedTo, setDelegatedTo] = useState<string | null>(null);
  // 받아 둔 상세가 있어도 다시 받을 때 404면(탈퇴 등) 더 볼 수 없는 스터디다 (CodeRabbit 리뷰)
  if (studyId === null || (detail.error instanceof ApiError && detail.error.status === 404)) {
    return <StudyNotFound title={TITLE} />;
  }
  if (detail.isLoadingError) {
    return (
      <section className="page">
        <h1>{TITLE}</h1>
        <ErrorNotice error={detail.error} fallback="스터디 정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      </section>
    );
  }
  const study = detail.data;
  if (study === undefined) {
    return <Loading />;
  }
  return (
    <section className="page settings">
      <div className="page-head">
        <div className="title-block">
          <p className="kicker">{TITLE}</p>
          <h1>{study.name}</h1>
        </div>
      </div>
      {detail.isRefetchError ? (
        <StaleNotice
          text={STALE_DETAIL}
          onRetry={() => {
            void detail.refetch();
          }}
          retrying={detail.isFetching}
        />
      ) : null}
      <div className="actions">
        <Link className="button button-quiet" to={`/studies/${String(study.id)}`}>
          스터디 상세
        </Link>
        <Link className="button button-quiet" to={`/studies/${String(study.id)}/today`}>
          오늘 현황
        </Link>
      </div>
      {delegatedTo !== null ? (
        <p className="notice notice-good" role="status">{`${delegatedTo}에게 방장을 넘겼어요.`}</p>
      ) : null}
      {study.myRole === 'OWNER' ? (
        <OwnerSettings study={study} onDelegated={setDelegatedTo} />
      ) : (
        <p className="notice">방장만 스터디 설정을 바꿀 수 있어요. 규칙과 예정된 변경은 스터디 상세에서 볼 수 있어요.</p>
      )}
    </section>
  );
}

function OwnerSettings({ study, onDelegated }: { study: Study; onDelegated: (login: string) => void }) {
  const group = study.mode === 'GROUP';
  // 닫는 중이거나 닫힌 스터디에서는 규칙을 바꾸거나 초대할 수 없다 (서버 409 STUDY_CLOSING·STUDY_CLOSED, S23)
  const open = closingPhase(study) === 'OPEN';
  return (
    <>
      <ClosingNotice study={study} />
      {open ? null : (
        <p className="muted">
          {study.status === 'CLOSED'
            ? '닫힌 스터디에서는 규칙 변경·초대·멤버 내보내기를 할 수 없어요.'
            : '닫기를 예약한 동안에는 규칙을 바꾸거나 초대할 수 없어요. 아래에서 닫기를 취소하면 다시 할 수 있어요.'}
        </p>
      )}
      <NameSection study={study} />
      {open ? <RulesSection study={study} /> : null}
      {group && open ? <InviteSection study={study} /> : null}
      {/* 혼자 쓰기 스터디는 공유가 없어 디스코드 칸을 숨긴다 (R15, 사람이 정함 2026-11-28). 넘길 멤버도 없다 */}
      {group ? <DiscordSection studyId={study.id} /> : null}
      {group ? <MembersSection study={study} onDelegated={onDelegated} /> : null}
      <ClosingSection study={study} />
    </>
  );
}

/** 방장이 아니게 됐으면(403: 다른 탭에서 넘김 등) 상세를 다시 불러와 방장이 아닌 화면으로 바꾼다. */
function refreshIfNotOwner(queryClient: QueryClient, studyId: number, error: unknown): void {
  if (error instanceof ApiError && error.status === 403) {
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(studyId) });
  }
}

/** 상세 캐시를 마지막으로 바꾼 때. 저장을 보낼 때 잡아 두고 응답이 왔을 때와 비교한다 (applySavedDetail). */
function detailVersion(queryClient: QueryClient, studyId: number): number | undefined {
  return queryClient.getQueryState(studyDetailQueryKey(studyId))?.dataUpdatedAt;
}

/**
 * 저장 응답(상세)으로 캐시를 바꾼다. 보낸 뒤에 상세가 다른 데서 바뀌었으면(방장을 넘김, 다시 받기) 늦게 온 응답으로 덮지 않고
 * 상세를 다시 받는다. 위임 전에 처리된 저장의 응답은 아직 방장(OWNER)이라 위임 결과를 덮을 수 있다 (CodeRabbit 리뷰).
 */
function applySavedDetail(queryClient: QueryClient, studyId: number, updated: Study, sentVersion: number | undefined): void {
  if (detailVersion(queryClient, studyId) !== sentVersion) {
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(studyId) });
    return;
  }
  queryClient.setQueryData(studyDetailQueryKey(studyId), updated);
}

/** 이름 바꾸기 (PATCH /api/studies/{id}의 name, 1~50자). */
function NameSection({ study }: { study: Study }) {
  const queryClient = useQueryClient();
  const [name, setName] = useState(study.name);
  const [nameError, setNameError] = useState<string | null>(null);
  const rename = useMutation({
    mutationFn: async (newName: string) =>
      unwrap(await api.PATCH('/api/studies/{studyId}', { params: { path: { studyId: study.id } }, body: { name: newName } })),
    onMutate: () => detailVersion(queryClient, study.id),
    onSuccess: async (updated, _newName, sentVersion) => {
      applySavedDetail(queryClient, study.id, updated, sentVersion);
      setName(updated.name);
      await queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
    onError: (error) => {
      refreshIfNotOwner(queryClient, study.id, error);
    },
  });
  const submit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = name.trim();
    const problem = studyNameProblem(trimmed);
    setNameError(problem);
    if (problem !== null) {
      return;
    }
    rename.mutate(trimmed);
  };
  return (
    <section className="settings-section" aria-labelledby="name-heading">
      <h2 id="name-heading">이름</h2>
      <form className="form" onSubmit={submit} noValidate>
        {/* 저장하는 동안 잠가 저장 응답이 그 뒤의 입력을 덮지 않게 한다 (CodeRabbit 리뷰) */}
        <fieldset className="form-lock" disabled={rename.isPending}>
          <div className="field">
            <label htmlFor="study-name">스터디 이름</label>
            <input
              id="study-name"
              value={name}
              maxLength={STUDY_NAME_MAX}
              onChange={(event) => {
                setName(event.target.value);
                rename.reset();
              }}
            />
          </div>
          {nameError !== null ? (
            <p className="notice notice-error" role="alert">
              {nameError}
            </p>
          ) : null}
          {rename.isError ? <ErrorNotice error={rename.error} fallback="이름을 바꾸지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
          {rename.isSuccess ? (
            <p className="notice notice-good" role="status">
              이름을 바꿨어요.
            </p>
          ) : null}
          <div className="actions">
            <button type="submit" className="button button-quiet" disabled={rename.isPending}>
              이름 바꾸기
            </button>
          </div>
        </fieldset>
      </form>
    </section>
  );
}

/**
 * 규칙 바꾸기 (PUT /api/studies/{id}/rules, api.md 4.4 '규칙 변경', S16 만들 것 2-5).
 * 폼은 마지막 예정 버전(없으면 지금 규칙)으로 채우고 그 id를 basedOnRuleId로 보낸다. 409면 상세를 다시 불러온다.
 * 마지막 버전이 바뀌었으면(다른 탭·새 방장) 새 값으로 다시 채우고 확인을 부탁한다. 그대로면(1기 첫날이 이미 시작되는 기준 시각, R2)
 * 입력을 두고 서버 안내만 보인다. 저장 전에 바뀐 항목이 언제부터 적용되는지(R2) 보여 준다. 1기 전이면 모두 1기 시작일부터다.
 * 1기 전인지는 오늘 현황의 studyDay로 본다 (rulePhase). 보내기 직전에 다시 받아 보여 준 때와 다르면 보내지 않는다.
 * 저장하는 동안(409 처리까지)은 입력을 잠근다.
 */
function RulesSection({ study }: { study: Study }) {
  const queryClient = useQueryClient();
  const today = useStudyToday(study.id, needsStudyDayForPhase(study));
  // 다시 받기가 실패했으면 받아 둔 날짜로 정하지 않는다 (CodeRabbit 리뷰)
  const phase = rulePhase(study, today.isError ? undefined : today.data?.studyDay);
  const [basedOn, setBasedOn] = useState(() => latestRule(study));
  const [form, setForm] = useState<RuleValues>(() => ruleValuesOf(latestRule(study)));
  const [notice, setNotice] = useState<Notice | null>(null);
  const refill = (version: Schemas['RuleResponse']) => {
    setBasedOn(version);
    setForm(ruleValuesOf(version));
  };
  const save = useMutation({
    mutationFn: async ({ values, basedOnRuleId, shownPhase }: RuleSave) => {
      // 화면을 연 채 1기 첫날이 됐을 수 있다(오늘 현황은 포커스가 바뀔 때만 다시 받는다). 1기 SCHEDULED면 보내기 전에 새로 받아,
      // 보여 준 적용 시점과 다르면 보내지 않는다. 받지 못하면 단정하지 않고 보낸다(적용일은 서버가 정한다) (CodeRabbit 리뷰).
      // 적용 시점을 모른다고 보여 줬으면 바뀐 것이 아니니 확인하지 않고 보낸다. 저장 뒤 안내는 응답으로 정한다 (spec-reviewer)
      if (shownPhase !== 'UNKNOWN' && needsStudyDayForPhase(study)) {
        const fresh = await queryClient.query({ ...studyTodayQuery(study.id), staleTime: 0 }).catch(() => undefined);
        if (fresh !== undefined && rulePhase(study, fresh.studyDay) !== shownPhase) {
          throw new RulePhaseChanged();
        }
      }
      return unwrap(
        await api.PUT('/api/studies/{studyId}/rules', {
          params: { path: { studyId: study.id } },
          body: { basedOnRuleId, ...values },
        }),
      );
    },
    onMutate: () => detailVersion(queryClient, study.id),
    onSuccess: (updated, { currentRuleId }, sentVersion) => {
      applySavedDetail(queryClient, study.id, updated, sentVersion);
      refill(latestRule(updated));
      setNotice({ tone: 'good', text: savedText(updated, currentRuleId) });
    },
    onError: async (error, { basedOnRuleId }) => {
      if (error instanceof RulePhaseChanged) {
        setNotice({
          tone: 'error',
          text: '적용 시점을 다시 확인했더니 달라졌어요. 바꾸려는 규칙의 적용 시점을 확인한 뒤 다시 저장해 주세요.',
        });
        return;
      }
      refreshIfNotOwner(queryClient, study.id, error);
      if (!(error instanceof ApiError) || error.status !== 409) {
        setNotice(null);
        return;
      }
      // 기준 버전이 마지막이 아니면 409다. 최신 상세를 받아 마지막 버전이 바뀌었는지 본다
      try {
        const fresh = await queryClient.query({
          queryKey: studyDetailQueryKey(study.id),
          queryFn: async () => unwrap(await api.GET('/api/studies/{studyId}', { params: { path: { studyId: study.id } } })),
          staleTime: 0,
        });
        const latest = latestRule(fresh);
        if (latest.id !== basedOnRuleId) {
          refill(latest);
          setNotice({
            tone: 'error',
            text: '다른 곳에서 규칙이 바뀌어 최신 규칙으로 다시 채웠어요. 확인한 뒤 바꿀 항목을 다시 고르고 저장해 주세요.',
          });
          return;
        }
      } catch {
        // 다시 불러오지 못하면 서버 안내만 보인다
      }
      setNotice(null);
    },
  });
  const update = <K extends keyof RuleValues>(key: K, value: RuleValues[K]) => {
    setForm((current) => ({ ...current, [key]: value }));
    setNotice(null);
    save.reset();
  };
  // 금액 칸은 벌금 방식이 없음이면 숨는다. 숨은 금액은 바꾸지 않고 기준 버전의 값을 보낸다 (CodeRabbit 리뷰)
  const values: RuleValues = form.penaltyType === 'NONE' ? { ...form, fineAmount: basedOn.fineAmount } : form;
  const changes = ruleChanges(basedOn, values);
  // 1기 전이면 1기 시작일이 첫 버전이라 첫날도 새 기준 시각에 시작한다(24시간). 기수 중에는 지난 기수 마지막 날이 지금 규칙의
  // 기준 시각으로 끝나니(R2), 예정된 변경이 이미 기준 시각을 바꿨어도 지금 규칙과 비교한다. 때를 모르면 말하지 않는다.
  const firstDay =
    phase !== 'IN_SEASON' || form.dayBoundary === basedOn.dayBoundary ? null : firstDayLengthText(study.rule, form);
  const groups = changeGroups(study, phase, changes);
  return (
    <section className="settings-section" aria-labelledby="rules-heading">
      <h2 id="rules-heading">규칙</h2>
      <h3>예정된 규칙 변경</h3>
      <UpcomingRules study={study} />
      <RuleApplyNote />
      <form
        className="form"
        onSubmit={(event) => {
          event.preventDefault();
          save.mutate({ values, basedOnRuleId: basedOn.id, currentRuleId: study.rule.id, shownPhase: phase });
        }}
        noValidate
      >
        <fieldset className="form-lock" disabled={save.isPending}>
          <RuleEditor rule={form} update={update} savedSelfReportMode={basedOn.selfReportMode} />
          <p className="muted">{timeZoneNote(study.timezone)}</p>
          {phase === 'UNKNOWN' && today.isError ? (
            <div className="stack">
              <p className="notice notice-warn">
                적용 시점을 확인하지 못했어요. 다시 불러오면 바꾸는 항목이 언제부터 적용되는지 보여 드려요.
              </p>
              <div className="actions">
                <button
                  type="button"
                  className="button button-quiet"
                  onClick={() => {
                    void today.refetch();
                  }}
                  disabled={today.isFetching}
                >
                  다시 불러오기
                </button>
              </div>
            </div>
          ) : null}
          <section className="change-groups" aria-labelledby="pending-heading" aria-live="polite">
            <h3 id="pending-heading">바꾸려는 규칙</h3>
            {changes.length === 0 ? (
              <p className="muted">바꾼 항목이 없어요.</p>
            ) : (
              groups.map(({ label, lines }) =>
                lines.length === 0 ? null : (
                  <div key={label}>
                    <p>{label}</p>
                    <ul className="rule-lines">
                      {lines.map((change) => (
                        <li key={change.text}>{change.text}</li>
                      ))}
                    </ul>
                  </div>
                ),
              )
            )}
            {firstDay !== null ? <p className="hint">{`새 기준 시각이 적용되는 첫날은 ${firstDay}이에요.`}</p> : null}
          </section>
          {save.isError && notice === null ? (
            <ErrorNotice error={save.error} fallback="규칙을 저장하지 못했어요. 잠시 뒤 다시 눌러 주세요." />
          ) : null}
          {notice !== null ? (
            <p className={notice.tone === 'good' ? 'notice notice-good' : 'notice notice-error'} role={notice.tone === 'good' ? 'status' : 'alert'}>
              {notice.text}
            </p>
          ) : null}
          <div className="actions">
            <button type="submit" className="button button-primary" disabled={save.isPending || changes.length === 0}>
              규칙 저장
            </button>
          </div>
        </fieldset>
      </form>
    </section>
  );
}

/** 테스트 게시 실패를 code로 나눠 안내한다 (api.md 4.4 오류 code). 등록 상태가 바뀌었을 수 있는 것은 상태를 다시 불러온다. */
const TEST_POST_FAILURES: Record<string, { text: string; refetch: boolean }> = {
  DISCORD_NOT_REGISTERED: { text: '등록한 웹훅이 없거나 꺼져 있어요.', refetch: true },
  DISCORD_WEBHOOK_GONE: {
    text: '테스트 게시를 보내지 못했어요. 디스코드에서 이 웹훅을 더 쓸 수 없어요.',
    refetch: true,
  },
  DISCORD_WEBHOOK_REJECTED: { text: '디스코드가 웹훅 요청을 거절했어요. 웹훅을 다시 만들어 등록해 주세요.', refetch: true },
  DISCORD_UNAVAILABLE: { text: '디스코드에 지금 닿지 않아요. 잠시 뒤 다시 눌러 주세요.', refetch: false },
};

/**
 * 초대 링크 만들기와 모두 끄기 (DELETE /api/studies/{id}/invitations, 사람이 정함 2026-12-26). 토큰 원문은 만들 때만 있어 전에 만든 링크를 보여 줄
 * 수 없으니, 하나를 고르지 않고 모두 끈다. 끄면 방금 만든 링크도 쓸 수 없어 만들기 칸을 처음으로 돌린다.
 */
function InviteSection({ study }: { study: Study }) {
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const [turnedOffCount, setTurnedOffCount] = useState(0);
  const [showTurnedOff, setShowTurnedOff] = useState(false);
  // 만들기와 끄기를 겹쳐 보내지 않는다. 응답 순서가 바뀌면 쓸 수 있는 새 링크를 꺼진 것처럼 치울 수 있다 (CodeRabbit PR #156)
  const creating = useIsMutating({ mutationKey: createInvitationKey(study.id) }) > 0;
  const turnOff = useMutation({
    mutationFn: async () => {
      unwrap(await api.DELETE('/api/studies/{studyId}/invitations', { params: { path: { studyId: study.id } } }));
    },
    onSuccess: () => {
      setConfirming(false);
      setTurnedOffCount((count) => count + 1);
      setShowTurnedOff(true);
    },
    onError: (error) => {
      setConfirming(false);
      refreshIfNotOwner(queryClient, study.id, error);
    },
  });
  return (
    <section className="settings-section" aria-labelledby="invite-heading">
      <h2 id="invite-heading">초대 링크</h2>
      {/* 새 링크를 만들면 '모두 껐어요' 안내를 치운다. 쓸 수 있는 링크 옆에 남으면 그 링크도 꺼진 것으로 읽힌다 */}
      <InviteLink
        key={turnedOffCount}
        studyId={study.id}
        timeZone={study.timezone}
        disabled={turnOff.isPending}
        onCreated={() => {
          setShowTurnedOff(false);
        }}
      />
      {confirming ? (
        <div className="withdraw-confirm">
          <p>초대 링크를 모두 끌까요? 전에 만든 링크로는 더 들어올 수 없어요. 이미 들어온 멤버는 그대로예요.</p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                turnOff.mutate();
              }}
              disabled={turnOff.isPending || creating}
            >
              모두 끄기
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                setConfirming(false);
              }}
              disabled={turnOff.isPending}
            >
              그대로 두기
            </button>
          </div>
        </div>
      ) : (
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              turnOff.reset();
              setShowTurnedOff(false);
              setConfirming(true);
            }}
          >
            초대 링크 모두 끄기
          </button>
        </div>
      )}
      {showTurnedOff ? (
        <p className="notice notice-good" role="status">
          초대 링크를 모두 껐어요. 다시 초대하려면 링크를 새로 만들어요.
        </p>
      ) : null}
      {turnOff.isError ? <ErrorNotice error={turnOff.error} fallback="초대 링크를 끄지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
    </section>
  );
}

/**
 * 디스코드 채널 웹훅 (api.md 4.4 '디스코드 채널', S16 만들 것 2-5). 처음 열 때 상태(등록 여부·켜짐·마지막 오류)를 조회한다.
 * 저장한 웹훅 주소는 다시 보여 주지 않는다 (2.6 화면 9 주의): 서버도 내보내지 않고, 등록한 뒤 입력칸을 비운다.
 */
function DiscordSection({ studyId }: { studyId: number }) {
  const queryClient = useQueryClient();
  const status = useQuery({
    queryKey: discordChannelQueryKey(studyId),
    queryFn: async () =>
      unwrap(await api.GET('/api/studies/{studyId}/channels/discord', { params: { path: { studyId } } })),
  });
  const [url, setUrl] = useState('');
  const [confirmingRemove, setConfirmingRemove] = useState(false);
  const [notice, setNotice] = useState<Notice | null>(null);
  const setStatus = (channel: Channel) => {
    queryClient.setQueryData(discordChannelQueryKey(studyId), channel);
  };
  const failed = (error: unknown, fallback: string) => {
    refreshIfNotOwner(queryClient, studyId, error);
    setNotice({ tone: 'error', text: error instanceof ApiError && error.detail !== undefined ? error.detail : fallback });
  };
  const change = useMutation({
    mutationFn: async (webhookUrl: string | null) =>
      unwrap(
        await api.PUT('/api/studies/{studyId}/channels/discord', {
          params: { path: { studyId } },
          // 서버는 webhookUrl이 없는 것과 null(해제)을 가르려고 본문을 JsonNode로 받아 명세의 본문 타입이 비어 있다 (DiscordChannelController)
          body: { webhookUrl } as unknown as Schemas['JsonNode'],
        }),
      ),
    onSuccess: (channel, webhookUrl) => {
      setStatus(channel);
      setConfirmingRemove(false);
      if (webhookUrl === null) {
        setNotice({ tone: 'good', text: '웹훅을 지웠어요. 디스코드에 게시하지 않아요.' });
      } else {
        setUrl('');
        setNotice({ tone: 'good', text: '등록했어요. 웹훅 주소는 다시 보여 주지 않아요. 테스트 게시로 확인해 보세요.' });
      }
    },
    onError: (error) => {
      setConfirmingRemove(false);
      failed(error, '웹훅을 저장하지 못했어요. 잠시 뒤 다시 눌러 주세요.');
    },
  });
  const testPost = useMutation({
    mutationFn: async () =>
      unwrap(await api.POST('/api/studies/{studyId}/channels/discord/test', { params: { path: { studyId } } })),
    onSuccess: (channel) => {
      setStatus(channel);
      setNotice({ tone: 'good', text: '테스트 메시지를 보냈어요. 디스코드 채널을 확인해 주세요.' });
    },
    onError: (error) => {
      const known = error instanceof ApiError && error.code !== undefined ? TEST_POST_FAILURES[error.code] : undefined;
      if (known === undefined) {
        failed(error, '테스트 게시를 하지 못했어요. 잠시 뒤 다시 눌러 주세요.');
        return;
      }
      setNotice({ tone: 'error', text: known.text });
      if (known.refetch) {
        void status.refetch();
      }
    },
  });
  const busy = change.isPending || testPost.isPending;
  const register = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = url.trim();
    if (trimmed === '') {
      setNotice({ tone: 'error', text: '웹훅 주소를 붙여 넣어 주세요.' });
      return;
    }
    change.mutate(trimmed);
  };
  const channel = status.data;
  return (
    <section className="settings-section" aria-labelledby="discord-heading">
      <h2 id="discord-heading">디스코드 채널</h2>
      <p className="muted">
        등록하면 마감 전 현황, 판정 결과, 주간 정산, 기수 요약을 이 채널에 자동으로 올려요. 디스코드 채널 설정의 연동 → 웹후크에서 만든
        주소를 붙여 넣어요.
      </p>
      {status.isPending ? <Loading /> : null}
      {status.isError && channel !== undefined ? (
        // 받아 둔 상태가 있는데 다시 받기(테스트 게시 실패 뒤 등)가 실패했다. 옛 상태가 지금처럼 보이지 않게 알린다 (CodeRabbit 리뷰)
        <StaleNotice
          text="디스코드 채널 상태를 새로 불러오지 못했어요. 아래는 마지막으로 받은 상태예요."
          onRetry={() => {
            void status.refetch();
          }}
          retrying={status.isFetching}
        />
      ) : null}
      {status.isError && channel === undefined ? (
        <div className="stack">
          <p className="notice notice-error" role="alert">
            디스코드 채널 상태를 불러오지 못했어요.
          </p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void status.refetch();
              }}
              disabled={status.isFetching}
            >
              다시 불러오기
            </button>
          </div>
        </div>
      ) : null}
      {channel !== undefined ? <ChannelState channel={channel} /> : null}
      {channel !== undefined ? (
        <form className="form" onSubmit={register} noValidate>
          <div className="field">
            <label htmlFor="discord-webhook-url">디스코드 채널 웹훅 주소</label>
            <input
              id="discord-webhook-url"
              type="url"
              inputMode="url"
              autoComplete="off"
              spellCheck={false}
              placeholder="https://discord.com/api/webhooks/…"
              value={url}
              onChange={(event) => {
                setUrl(event.target.value);
                setNotice(null);
              }}
            />
            {channel.registered ? <p className="hint">새 주소를 등록하면 지금 웹훅을 바꿔요.</p> : null}
          </div>
          <div className="actions">
            <button type="submit" className="button button-quiet" disabled={busy}>
              웹훅 등록
            </button>
            {channel.registered && channel.enabled ? (
              <button
                type="button"
                className="button button-quiet"
                onClick={() => {
                  setNotice(null);
                  testPost.mutate();
                }}
                disabled={busy}
              >
                테스트 게시
              </button>
            ) : null}
            {channel.registered && !confirmingRemove ? (
              <button
                type="button"
                className="button button-quiet"
                onClick={() => {
                  setNotice(null);
                  setConfirmingRemove(true);
                }}
                disabled={busy}
              >
                웹훅 지우기
              </button>
            ) : null}
          </div>
          {confirmingRemove ? (
            <div className="withdraw-confirm">
              <p>웹훅을 지울까요? 디스코드에 더 게시하지 않아요. 다시 쓰려면 주소를 다시 등록해요.</p>
              <div className="actions">
                <button
                  type="button"
                  className="button button-quiet"
                  onClick={() => {
                    change.mutate(null);
                  }}
                  disabled={busy}
                >
                  지우기
                </button>
                <button
                  type="button"
                  className="button button-quiet"
                  onClick={() => {
                    setConfirmingRemove(false);
                  }}
                  disabled={busy}
                >
                  그대로 두기
                </button>
              </div>
            </div>
          ) : null}
        </form>
      ) : null}
      {notice !== null ? (
        <p className={notice.tone === 'good' ? 'notice notice-good' : 'notice notice-error'} role={notice.tone === 'good' ? 'status' : 'alert'}>
          {notice.text}
        </p>
      ) : null}
    </section>
  );
}

/** 등록 여부·켜짐·마지막 오류. 등록됐는데 꺼졌으면 디스코드가 404·401·403을 줘서 서버가 끈 것이다 (5.8). */
function ChannelState({ channel }: { channel: Channel }) {
  if (!channel.registered) {
    return (
      <p className="channel-state">
        <span className="status status-neutral">등록하지 않았어요</span>
      </p>
    );
  }
  return (
    <div className="stack">
      <p className="channel-state">
        <span className={channel.enabled ? 'status status-good' : 'status status-bad'}>{channel.enabled ? '게시 중' : '꺼짐'}</span>
        {channel.lastError !== null && channel.lastError !== undefined ? (
          <span className="muted">{`마지막 오류: ${channel.lastError}`}</span>
        ) : null}
      </p>
      {!channel.enabled ? (
        <p className="notice notice-warn">디스코드에서 웹훅이 지워졌거나 쓸 수 없어 게시를 멈췄어요. 웹훅을 다시 만들어 등록해 주세요.</p>
      ) : null}
    </div>
  );
}

/** 바꾼 항목을 적용 시점별로 묶는다 (R2). 1기 전이면 한 묶음, 때를 모르면 나누지 않는다. */
function changeGroups(study: Study, phase: RulePhase, changes: RuleChange[]): { label: string; lines: RuleChange[] }[] {
  if (phase === 'BEFORE_FIRST_SEASON') {
    return [{ label: firstSeasonFromLabel(study), lines: changes }];
  }
  if (phase === 'UNKNOWN') {
    return [{ label: '바꾸는 항목', lines: changes }];
  }
  return (['NEXT_DAY', 'NEXT_SEASON'] as const satisfies readonly ApplyFrom[]).map((from) => ({
    label: APPLY_FROM_LABEL[from],
    lines: changes.filter((change) => change.from === from),
  }));
}

/** 규칙 저장 요청. 지금 규칙 id는 저장 뒤 서버가 고른 경로를 알려고 같이 둔다 (savedText). */
interface RuleSave {
  values: RuleValues;
  basedOnRuleId: number;
  currentRuleId: number;
  shownPhase: RulePhase;
}

/** 보내기 직전에 다시 받은 오늘 현황으로 본 적용 시점이 화면에 보여 준 것과 다르다. */
class RulePhaseChanged extends Error {}

/**
 * 규칙 저장 뒤 안내 (R2). 서버 응답으로 서버가 고른 경로를 안다: 1기 전이면 1기 시작일 버전 하나를 새로 만들어 지금 규칙의 id가
 * 바뀌고(첫 버전도 1기 시작일), 기수 중이면 다음 스터디 일부터의 버전만 바꿔 지금 규칙은 그대로다 (StudyRuleService). 기수 중에는
 * 서버가 준 예정된 변경(실제 적용 시작일)을 가리킨다.
 */
function savedText(updated: Study, currentRuleId: number): string {
  if (needsStudyDayForPhase(updated) && updated.rule.id !== currentRuleId) {
    return `규칙을 저장했어요. ${firstSeasonFromLabel(updated)} 바뀌어요.`;
  }
  return updated.upcomingRules.length === 0
    ? '규칙을 저장했어요. 예정된 규칙 변경이 없어져 지금 규칙이 그대로 이어져요.'
    : '규칙을 저장했어요. 예정된 규칙 변경에 적힌 날부터 바뀌어요.';
}

/**
 * 멤버와 방장 넘기기 (PATCH /api/studies/{id}의 ownerUserId). 멤버 목록 API가 없어 오늘 현황의 멤버 중 지금 멤버(`active`)를 쓴다.
 * 오늘 현황에는 오늘 나간 사람도 남아 있지만(R14) 거짓이라 목록과 넘길 사람에서 빠진다 (api.md 4.4 '현황 멤버가 지금 멤버인지').
 * 받은 뒤에 나간 사람에게 넘기면 서버가 400을 준다: 안내하고 400 뒤에 명단을 새로 받을 때까지 그 사람을 뺀다. 넘기면 되돌리려면 새 방장이 다시 넘겨야 해서 한 번 더
 * 묻는다. 멤버마다 내보내기도 있다 ({@link RemoveMember}, S23).
 */
function MembersSection({ study, onDelegated }: { study: Study; onDelegated: (login: string) => void }) {
  const queryClient = useQueryClient();
  const meId = useMe().data?.id;
  const today = useStudyToday(study.id);
  const todayKey = studyTodayQuery(study.id).queryKey;
  // 오늘 현황을 받아 성공한 횟수. 내용이 같아 data 참조가 그대로여도(structural sharing) 오르고, 받기가 실패하면 오르지 않는다.
  // useQuery 결과에는 없어 쿼리 캐시에서 읽는다. 이 키에 setQueryData를 하면 받지 않아도 올라 아래 400 제외가 풀리니, 그런 곳을
  // 더할 때는 이 제외를 다시 본다(지금은 없다)
  const subscribeToday = useCallback((onChange: () => void) => queryClient.getQueryCache().subscribe(onChange), [queryClient]);
  const todayUpdates = useSyncExternalStore(subscribeToday, () => queryClient.getQueryState(todayKey)?.dataUpdateCount ?? 0);
  // 넘기기가 400이면 그 사람은 받은 뒤에 나가 지금 멤버가 아니라서(본문이 ownerUserId뿐이면 서버의 400은 이것뿐) 400 뒤에 명단을
  // 새로 받을 때까지 목록과 넘길 사람에서 뺀다(받기가 실패하면 계속 뺀다). 400 뒤의 받기는 400 뒤에 시작해(진행 중이던 받기는
  // refetch가 취소한다) 그 명단의 active는 400 뒤의 멤버십이다: 나갔으면 빠지고, 그사이 다시 가입했으면 내용이 같아도 보인다
  const [notMembers, setNotMembers] = useState<ReadonlyMap<number, number>>(() => new Map());
  const members = (today.data?.members ?? []).filter(
    (member) => member.active && notMembers.get(member.userId) !== todayUpdates,
  );
  const candidates = members.filter((member) => member.userId !== meId && member.role !== 'OWNER');
  // 내보냈거나(204) 이미 나갔으면(404) 넘기기의 400과 같이 명단을 새로 받을 때까지 그 사람을 뺀다
  const exclude = (userId: number) => {
    const shown = queryClient.getQueryState(todayKey);
    if (shown?.data !== undefined) {
      const shownUpdates = shown.dataUpdateCount;
      setNotMembers((current) => new Map(current).set(userId, shownUpdates));
    }
  };
  const [removingId, setRemovingId] = useState<number | null>(null);
  const remove = useMutation({
    mutationFn: async (member: { userId: number; login: string }) => {
      unwrap(
        await api.DELETE('/api/studies/{studyId}/members/{userId}', {
          params: { path: { studyId: study.id, userId: member.userId } },
        }),
      );
    },
    onSuccess: async (_data, member) => {
      setRemovingId(null);
      exclude(member.userId);
      await queryClient.invalidateQueries({ queryKey: studyQueryKey(study.id) });
    },
    onError: async (error, member) => {
      setRemovingId(null);
      if (error instanceof ApiError && error.status === 404) {
        exclude(member.userId);
      }
      // 방장이 아니게 됐거나(403) 스터디가 닫혔으면(409) 상세를 다시 받아 화면을 맞춘다
      await queryClient.invalidateQueries({ queryKey: studyQueryKey(study.id) });
    },
  });
  const canRemove = study.status !== 'CLOSED';
  const [chosen, setChosen] = useState<number | null>(null);
  const target = candidates.find((member) => member.userId === chosen) ?? candidates[0];
  // 묻는 동안 명단을 다시 받으면 그 사람이 빠질 수 있다(날이 바뀜 등). 물어본 사람에게만 보내고, 빠졌으면 묻기를 닫는다 (CodeRabbit 리뷰)
  const [confirmingId, setConfirmingId] = useState<number | null>(null);
  const confirmTarget = confirmingId === null ? undefined : candidates.find((member) => member.userId === confirmingId);
  const confirmTargetGone = confirmingId !== null && confirmTarget === undefined;
  const delegate = useMutation({
    mutationFn: async (member: { userId: number; login: string }) =>
      unwrap(
        await api.PATCH('/api/studies/{studyId}', {
          params: { path: { studyId: study.id } },
          body: { ownerUserId: member.userId },
        }),
      ),
    onSuccess: async (updated, member) => {
      onDelegated(member.login);
      queryClient.setQueryData(studyDetailQueryKey(study.id), updated);
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: studyQueryKey(study.id),
          predicate: (query) => query.queryKey[2] !== 'detail',
        }),
        queryClient.invalidateQueries({ queryKey: myStudiesQueryKey }),
      ]);
    },
    onError: (error, member) => {
      setConfirmingId(null);
      refreshIfNotOwner(queryClient, study.id, error);
      // 캐시에 이미 들어온 명단(아직 그리지 않았어도)까지의 받은 횟수에 묶어, 그 뒤에 성공한 받기부터 active가 정하게 한다
      if (error instanceof ApiError && error.status === 400) {
        exclude(member.userId);
      }
      void today.refetch();
    },
  });
  return (
    <section className="settings-section" aria-labelledby="members-heading">
      <h2 id="members-heading">멤버와 방장 넘기기</h2>
      {today.isPending ? <Loading /> : null}
      {today.isError && today.data === undefined ? (
        <div className="stack">
          <ErrorNotice error={today.error} fallback="멤버 목록을 불러오지 못했어요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void today.refetch();
              }}
              disabled={today.isFetching}
            >
              다시 불러오기
            </button>
          </div>
        </div>
      ) : null}
      {today.data !== undefined ? (
        <>
          <ul className="member-list" aria-label="멤버">
            {members.map((member) => (
              <li key={member.userId} className="member">
                {member.avatarUrl ? (
                  <img className="avatar" src={member.avatarUrl} alt="" width={32} height={32} />
                ) : (
                  <span className="avatar avatar-empty" aria-hidden="true" />
                )}
                <div className="member-head">
                  <span className="member-login">{member.login}</span>
                  {member.userId === meId ? <span className="badge">나</span> : null}
                  {member.role === 'OWNER' ? <span className="badge badge-quiet">방장</span> : null}
                </div>
                {canRemove && candidates.includes(member) ? (
                  <RemoveMember
                    login={member.login}
                    confirming={removingId === member.userId}
                    busy={remove.isPending}
                    onAsk={() => {
                      remove.reset();
                      setRemovingId(member.userId);
                    }}
                    onCancel={() => {
                      setRemovingId(null);
                    }}
                    onRemove={() => {
                      remove.mutate(member);
                    }}
                  />
                ) : null}
              </li>
            ))}
          </ul>
          {remove.isSuccess ? (
            <p className="notice notice-good" role="status">{`${remove.variables.login} 님을 내보냈어요.`}</p>
          ) : null}
          {remove.isError ? <ErrorNotice error={remove.error} fallback="멤버를 내보내지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
          {target === undefined ? (
            <p className="muted">넘길 멤버가 없어요. 초대 링크로 멤버를 먼저 모아요.</p>
          ) : (
            <div className="stack">
              <div className="field">
                <label htmlFor="new-owner">새 방장</label>
                <select
                  id="new-owner"
                  value={target.userId}
                  onChange={(event) => {
                    setChosen(Number(event.target.value));
                    setConfirmingId(null);
                    delegate.reset();
                  }}
                  disabled={delegate.isPending}
                >
                  {candidates.map((member) => (
                    <option key={member.userId} value={member.userId}>
                      {member.login}
                    </option>
                  ))}
                </select>
                <p className="hint">넘기면 규칙·초대·디스코드를 바꿀 수 없어요. 넘긴 뒤에는 스터디를 나갈 수 있어요.</p>
              </div>
              {confirmTarget !== undefined ? (
                <div className="withdraw-confirm">
                  <p>{`정말 ${confirmTarget.login}에게 방장을 넘길까요? 되돌리려면 ${confirmTarget.login}이 다시 넘겨 줘야 해요. 전에 만든 초대 링크는 모두 꺼져요.`}</p>
                  <div className="actions">
                    <button
                      type="button"
                      className="button button-quiet"
                      onClick={() => {
                        delegate.mutate(confirmTarget);
                      }}
                      disabled={delegate.isPending}
                    >
                      넘기기
                    </button>
                    <button
                      type="button"
                      className="button button-quiet"
                      onClick={() => {
                        setConfirmingId(null);
                      }}
                      disabled={delegate.isPending}
                    >
                      그대로 두기
                    </button>
                  </div>
                </div>
              ) : (
                <>
                  {confirmTargetGone ? (
                    <p className="notice notice-warn" role="alert">
                      넘기려던 멤버가 목록에서 빠졌어요. 다시 골라 주세요.
                    </p>
                  ) : null}
                  <div className="actions">
                    <button
                      type="button"
                      className="button button-quiet"
                      onClick={() => {
                        delegate.reset();
                        setConfirmingId(target.userId);
                      }}
                    >
                      방장 넘기기
                    </button>
                  </div>
                </>
              )}
            </div>
          )}
          {delegate.isError ? <ErrorNotice error={delegate.error} fallback="방장을 넘기지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
        </>
      ) : null}
    </section>
  );
}

/** 멤버 한 명 내보내기 (DELETE /api/studies/{id}/members/{userId}, R14, S23). 다시 가입할 수 없으니 한 번 더 묻는다. */
function RemoveMember({
  login,
  confirming,
  busy,
  onAsk,
  onCancel,
  onRemove,
}: {
  login: string;
  confirming: boolean;
  busy: boolean;
  onAsk: () => void;
  onCancel: () => void;
  onRemove: () => void;
}) {
  if (!confirming) {
    return (
      <button type="button" className="button button-quiet member-remove" aria-label={`${login} 내보내기`} onClick={onAsk} disabled={busy}>
        내보내기
      </button>
    );
  }
  return (
    <div className="withdraw-confirm member-remove-confirm">
      <p>
        {`정말 ${login} 님을 내보낼까요? 이 스터디에 다시 가입할 수 없어요. 오늘은 내보내기 전까지 센 풀이로 판정하고, 지난 기록과 정산은 남아요.`}
      </p>
      <div className="actions">
        <button type="button" className="button button-quiet" onClick={onRemove} disabled={busy}>
          내보내기
        </button>
        <button type="button" className="button button-quiet" onClick={onCancel} disabled={busy}>
          그대로 두기
        </button>
      </div>
    </div>
  );
}

/**
 * 스터디 닫기와 닫기 취소 (POST·DELETE /api/studies/{id}/closing, R14, S23). 누른 날까지는 평소대로이고 그날을 판정한 뒤 닫힌다. 닫힌 뒤에는
 * 되돌릴 수 없어 한 번 더 묻는다. 닫히는 날이 끝나기 전에는 취소할 수 있다 (사람이 정함 2026-12-23). 혼자 쓰기 스터디도 닫을 수 있다 (R15).
 */
function ClosingSection({ study }: { study: Study }) {
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const change = useMutation({
    mutationFn: async (action: 'close' | 'cancel') => {
      const params = { params: { path: { studyId: study.id } } };
      return unwrap(
        action === 'close'
          ? await api.POST('/api/studies/{studyId}/closing', params)
          : await api.DELETE('/api/studies/{studyId}/closing', params),
      );
    },
    onMutate: () => detailVersion(queryClient, study.id),
    onSuccess: async (updated, _action, sentVersion) => {
      setConfirming(false);
      applySavedDetail(queryClient, study.id, updated, sentVersion);
      await queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
    onError: async () => {
      setConfirming(false);
      // 방장이 아니게 됐거나(403) 그새 닫혔으면(409) 상세를 다시 받아 화면을 맞춘다
      await queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(study.id) });
    },
  });
  const phase = closingPhase(study);
  return (
    <section className="settings-section" aria-labelledby="closing-heading">
      <h2 id="closing-heading">스터디 닫기</h2>
      {phase === 'CLOSED' ? (
        <p className="muted">닫힌 스터디는 다시 열 수 없어요. 이의 신청과 정산 기록은 계속 할 수 있어요.</p>
      ) : phase === 'CLOSING' ? (
        <>
          <p className="muted">닫히는 날이 끝나기 전에는 취소할 수 있어요. 취소하면 이번 기수와 다음 기수가 예약하기 전으로 돌아가요.</p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                change.mutate('cancel');
              }}
              disabled={change.isPending}
            >
              닫기 취소
            </button>
          </div>
        </>
      ) : confirming ? (
        <div className="withdraw-confirm">
          <p>
            정말 닫을까요? 이번 기수는 오늘 끝나고 다음 기수는 시작하지 않아요. 오늘까지는 평소대로 풀이를 세고 판정해요. 오늘이 끝나면
            되돌릴 수 없어요.
          </p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                change.mutate('close');
              }}
              disabled={change.isPending}
            >
              오늘까지 하고 닫기
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                setConfirming(false);
              }}
              disabled={change.isPending}
            >
              그대로 두기
            </button>
          </div>
        </div>
      ) : (
        <>
          <p className="muted">오늘까지 하고 스터디를 끝내요. 지난 현황과 정산은 닫힌 뒤에도 볼 수 있어요.</p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                change.reset();
                setConfirming(true);
              }}
            >
              스터디 닫기
            </button>
          </div>
        </>
      )}
      {change.isSuccess ? (
        <p className="notice notice-good" role="status">
          {change.variables === 'close' ? '닫기를 예약했어요.' : '닫기를 취소했어요.'}
        </p>
      ) : null}
      {change.isError ? <ErrorNotice error={change.error} fallback="저장하지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
    </section>
  );
}
