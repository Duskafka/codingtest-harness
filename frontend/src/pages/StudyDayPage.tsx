import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { browser } from '../browser';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { problemTitle } from '../solves/solveText';
import { dayStatusLabel, progressText } from '../studies/myDay';
import { kakaoKey, kakaoTextTemplate } from '../share/kakao';
import { shareCardQueryKey, studyDayQueryKey, studyDetailQueryKey, studyQueryKey } from '../studies/queries';
import { StudyNotFound } from '../studies/StudyNotFound';
import { addDays, formatDayClock, formatInstant, formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { myStudiesQueryKey } from './MyStudiesPage';

type Study = Schemas['StudyDetailResponse'];
type Day = Schemas['StudyDayStatusResponse'];
type Member = Schemas['MemberResponse'];
type Kind = 'today' | 'day';

const TITLES: Record<Kind, string> = { today: '오늘 현황', day: '그날 상세' };
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const won = new Intl.NumberFormat('ko-KR');
/** 카카오톡 공유가 미리 받아 둔 공유 카드를 다시 받는 간격. 화면을 보는 동안의 간격이다 (탭이 뒤에 있으면 멈춘다, 쿼리 기본값). */
const SHARE_CARD_REFRESH_MS = 60_000;
/**
 * 카카오톡으로 보낼 수 있는 공유 카드의 나이 한도. 받은 지 이보다 오래된 카드는 보내지 않고 새로 받는다
 * (탭이 뒤에 있었거나 기기가 잠들었던 뒤). 다시 받는 간격의 두 배라 화면을 보는 동안에는 버튼이 꺼지지 않는다.
 */
const SHARE_CARD_MAX_AGE_MS = 2 * SHARE_CARD_REFRESH_MS;

/**
 * 오늘 현황 (화면 6, `/studies/{id}/today`)과 그날 상세 (`/studies/{id}/days/{날짜}`, product.md 2.6 화면 경로).
 * 두 API의 응답 모양이 같아 한 화면이 그린다. 멤버별 완료·남음·면제, 최근 풀이, 공유 버튼(방장)을 보여 주고,
 * 오늘이면 내 오늘 칸에 면제권(화면 8)과 수동 인증 링크를 둔다 (사람이 정함 2026-12-12 "면제권은 오늘 현황 안").
 */
export function StudyDayPage({ kind }: { kind: Kind }) {
  return (
    <RequireLogin title={TITLES[kind]} reason="스터디 현황은 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <StudyDay kind={kind} />
    </RequireLogin>
  );
}

function StudyDay({ kind }: { kind: Kind }) {
  const params = useParams();
  const studyId = Number(params.studyId);
  const date = kind === 'today' ? 'today' : (params.date ?? '');
  const valid = Number.isSafeInteger(studyId) && studyId > 0 && (kind === 'today' || DATE.test(date));
  const study = useQuery({
    queryKey: studyDetailQueryKey(studyId),
    queryFn: async () => unwrap(await api.GET('/api/studies/{studyId}', { params: { path: { studyId } } })),
    enabled: valid,
  });
  const day = useQuery({
    queryKey: studyDayQueryKey(studyId, date),
    queryFn: async () =>
      kind === 'today'
        ? unwrap(await api.GET('/api/studies/{studyId}/today', { params: { path: { studyId } } }))
        : unwrap(await api.GET('/api/studies/{studyId}/days/{date}', { params: { path: { studyId, date } } })),
    enabled: valid,
  });

  if (!valid) {
    return <StudyNotFound title={TITLES[kind]} />;
  }
  const failed = study.isLoadingError ? study.error : day.isLoadingError ? day.error : null;
  if (failed !== null) {
    if (failed instanceof ApiError && failed.status === 404) {
      return <StudyNotFound title={TITLES[kind]} />;
    }
    return (
      <section className="page">
        <h1>{TITLES[kind]}</h1>
        <ErrorNotice error={failed} fallback="현황을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
        {kind === 'day' ? (
          // 스터디를 만든 날 전·아직 오지 않은 날은 400이다. 화면의 링크는 그런 날로 가지 않지만 주소를 직접 열 수 있으니 돌아갈 길을 준다 (CodeRabbit 리뷰)
          <p>
            <Link to={`/studies/${String(studyId)}/today`}>오늘 현황으로</Link>
          </p>
        ) : null}
      </section>
    );
  }
  if (study.data === undefined || day.data === undefined) {
    return <Loading />;
  }
  // 받아 둔 현황이 있는데 다시 받기가 실패했다(면제권을 쓴 뒤 등). 옛 내용이 지금처럼 보이지 않게 알린다 (CodeRabbit 리뷰)
  const stale = study.isRefetchError || day.isRefetchError;
  const retry = () => {
    void study.refetch();
    void day.refetch();
  };
  return <StudyDayView kind={kind} study={study.data} day={day.data} stale={stale} onRetry={retry} />;
}

function StudyDayView({
  kind,
  study,
  day,
  stale,
  onRetry,
}: {
  kind: Kind;
  study: Study;
  day: Day;
  stale: boolean;
  onRetry: () => void;
}) {
  const meId = useMe().data?.id;
  const mine = day.members.find((member) => member.userId === meId);
  const clock = (instant: string) => formatDayClock(instant, day.studyDay, study.timezone);
  const { done, remaining, exempt } = day.summary;
  return (
    <section className="page study-day">
      <div className="page-head">
        <div className="title-block">
          <p className="kicker">{`${TITLES[kind]} · ${formatStudyDay(day.studyDay)}`}</p>
          <h1>{study.name}</h1>
        </div>
        {day.today && study.myRole === 'OWNER' && study.mode === 'GROUP' ? <Share studyId={study.id} /> : null}
      </div>
      <p className="study-links">
        <Link to={`/studies/${String(study.id)}`}>스터디 정보</Link>
        <Link to={`/studies/${String(study.id)}/settlement`}>정산</Link>
        {study.myRole === 'OWNER' ? <Link to={`/studies/${String(study.id)}/settings`}>스터디 설정</Link> : null}
      </p>
      {stale ? (
        <StaleNotice text="현황을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요." onRetry={onRetry} />
      ) : null}
      <p className="day-times">
        {day.today ? `마감 ${clock(day.endsAt)} · 유예 ${clock(day.graceEndsAt)}까지 ` : `마감 ${clock(day.endsAt)} `}
        <span className="muted">{timeZoneNote(study.timezone)}</span>
      </p>
      {!day.inSeason ? (
        <p className="notice">기수 밖의 날이라 아무도 판정하지 않아요.</p>
      ) : day.restDay ? (
        <p className="notice">쉬는 날이에요. 이날은 아무도 실패로 판정하지 않아요.</p>
      ) : null}
      <p className="day-summary">{`완료 ${String(done)}명 · 남음 ${String(remaining)}명 · 면제 ${String(exempt)}명`}</p>
      {day.today && mine !== undefined ? <MyToday study={study} day={day} mine={mine} stale={stale} /> : null}
      <section className="stack" aria-labelledby="members-heading">
        <h2 id="members-heading">멤버</h2>
        <ul className="member-list" aria-label="멤버별 현황">
          {day.members.map((member) => (
            <MemberRow key={member.userId} member={member} day={day} isMe={member.userId === meId} />
          ))}
        </ul>
      </section>
      <RecentSolves day={day} timeZone={study.timezone} />
      <DayNav studyId={study.id} firstStudyDay={study.firstStudyDay} day={day} />
    </section>
  );
}

function MemberRow({ member, day, isMe }: { member: Member; day: Day; isMe: boolean }) {
  const { label, tone, counted } = dayStatusLabel(member);
  const fine = fineText(day.penaltyType, member);
  return (
    <li className="member">
      {member.avatarUrl ? (
        <img className="avatar" src={member.avatarUrl} alt="" width={32} height={32} />
      ) : (
        <span className="avatar avatar-empty" aria-hidden="true" />
      )}
      <div className="member-main">
        <div className="member-head">
          <span className="member-login">{member.login}</span>
          {isMe ? <span className="badge">나</span> : null}
          {member.role === 'OWNER' ? <span className="badge badge-quiet">방장</span> : null}
        </div>
        <div className="member-facts">
          <span className={`status status-${tone}`}>{label}</span>
          {counted ? <span>{progressText(member.solvedCount, day.dailyGoal)}</span> : null}
          {/* 면제권을 쓰고도 목표를 채우면 상태는 완료다. 면제권을 쓴 사실은 따로 보인다 (S10 exemptionUsed 설명, 5.7) */}
          {member.exemptionUsed && label !== '면제권 사용' ? <span className="badge badge-quiet">면제권 사용</span> : null}
          {fine !== null ? <span className="muted">{fine}</span> : null}
          {member.selfReportRatio != null ? (
            <span className="muted">{`수동 인증 ${String(Math.round(member.selfReportRatio * 100))}%`}</span>
          ) : null}
        </div>
      </div>
    </li>
  );
}

/** 그 기수의 실패 횟수와 금액 (api.md 4.4 '현황의 정산 표시'). 벌금 방식이 없거나 기수 밖이면 서버가 null을 준다. */
function fineText(penaltyType: Day['penaltyType'], member: Member): string | null {
  if (member.failCount == null || member.fineTotal == null) {
    return null;
  }
  const amount = `${won.format(member.fineTotal)}원`;
  const count = `실패 ${String(member.failCount)}번`;
  return penaltyType === 'DEPOSIT_REFUND' ? `${count} · 보증금에서 ${amount}` : `${count} · ${amount}`;
}

/** 내 오늘 칸: 내 상태, 면제권(화면 8), 수동 인증 링크. 오늘일 때만 보인다. */
function MyToday({ study, day, mine, stale }: { study: Study; day: Day; mine: Member; stale: boolean }) {
  const { label, tone, counted } = dayStatusLabel(mine);
  // 쉬는 날·판정하지 않는 날(가입한 날, 기수 밖)·판정한 날은 면제권을 쓸 일이 없다 (서버도 400·409)
  const exemptionOpen =
    day.inSeason && !day.restDay && mine.status !== 'NOT_JUDGED' && mine.result == null && mine.exemptionsRemaining != null;
  return (
    <section className="my-today" aria-labelledby="my-today-heading">
      <h2 id="my-today-heading">내 오늘</h2>
      <p className="my-today-status">
        <span className={`status status-${tone}`}>{label}</span>
        {counted ? <span>{progressText(mine.solvedCount, day.dailyGoal)}</span> : null}
      </p>
      {exemptionOpen ? (
        <Exemption
          studyId={study.id}
          studyDay={day.studyDay}
          mine={mine}
          perSeason={study.rule.exemptionsPerSeason}
          deadline={formatDayClock(day.endsAt, day.studyDay, study.timezone)}
          stale={stale}
        />
      ) : null}
      <div className="actions">
        <Link className="button button-quiet" to={`/solves?study=${String(study.id)}`}>
          수동 인증하기
        </Link>
      </div>
    </section>
  );
}

/**
 * 면제권 (화면 8, R8·OD-09): 남은 개수, 사용·취소, 마감 시각. 오늘만, 마감 전까지 쓰고 취소할 수 있다.
 * 마감 전에는 취소로 되돌릴 수 있어 쓰기 전에 다시 묻지 않는다. 결과는 현황을 다시 불러와 보여 준다.
 */
function Exemption({
  studyId,
  studyDay,
  mine,
  perSeason,
  deadline,
  stale,
}: {
  studyId: number;
  studyDay: string;
  mine: Member;
  perSeason: number;
  deadline: string;
  /** 현황을 다시 받지 못해 mine이 옛 상태일 수 있다. 그동안 쓰기·취소를 두지 않는다 */
  stale: boolean;
}) {
  const queryClient = useQueryClient();
  // 거절(409: 그새 목표를 채움 등)돼도 지금 상태를 다시 받아 화면을 맞춘다
  const refresh = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: [...studyQueryKey(studyId), 'day'] }),
      queryClient.invalidateQueries({ queryKey: myStudiesQueryKey }),
      // 방장이면 카카오톡 공유가 미리 받아 둔 카드의 면제 수도 바뀐다
      queryClient.invalidateQueries({ queryKey: shareCardQueryKey(studyId) }),
    ]);
  };
  const use = useMutation({
    mutationFn: async () =>
      unwrap(await api.POST('/api/studies/{studyId}/exemptions', { params: { path: { studyId } }, body: { studyDay } })),
    onSettled: refresh,
  });
  const cancel = useMutation({
    mutationFn: async () =>
      unwrap(await api.DELETE('/api/studies/{studyId}/exemptions/{studyDay}', { params: { path: { studyId, studyDay } } })),
    onSettled: refresh,
  });
  const remaining = mine.exemptionsRemaining ?? 0;
  const canUse = !mine.exemptionUsed && mine.status === 'REMAINING' && remaining > 0;
  const busy = use.isPending || cancel.isPending;
  if (perSeason === 0 && !mine.exemptionUsed) {
    // 이번 기수 규칙의 기수당 면제권이 0개(R1 범위 0~10)면 쓴 적이 없으니 '다 썼다'고 하지 않는다.
    // 기수당 면제권은 다음 기수부터 바뀔 수 있어(R2) 스터디가 아니라 이번 기수를 두고 말한다
    return (
      <div className="exemption">
        <p className="muted">이번 기수에는 면제권이 없어요.</p>
      </div>
    );
  }
  return (
    <div className="exemption">
      <p className="exemption-count">{`남은 면제권 ${String(remaining)}/${String(perSeason)}개`}</p>
      {mine.exemptionUsed ? (
        <>
          <p>오늘 면제권을 썼어요.</p>
          <p className="hint">목표를 채우면 판정 때 성공이 되고 면제권은 돌려받아요.</p>
        </>
      ) : remaining === 0 ? (
        <p className="muted">이번 기수 면제권을 다 썼어요.</p>
      ) : null}
      {!stale && (mine.exemptionUsed || canUse) ? (
        <div className="actions">
          {mine.exemptionUsed ? (
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                use.reset();
                cancel.mutate();
              }}
              disabled={busy}
            >
              면제권 취소
            </button>
          ) : (
            <button
              type="button"
              className="button button-primary"
              onClick={() => {
                cancel.reset();
                use.mutate();
              }}
              disabled={busy}
            >
              면제권 쓰기
            </button>
          )}
          <p className="hint">{`마감(${deadline}) 전까지 쓰고 취소할 수 있어요.`}</p>
        </div>
      ) : null}
      {use.isError ? <ErrorNotice error={use.error} fallback="면제권을 쓰지 못했어요. 다시 눌러 주세요." /> : null}
      {cancel.isError ? <ErrorNotice error={cancel.error} fallback="면제권을 취소하지 못했어요. 다시 눌러 주세요." /> : null}
    </div>
  );
}

/**
 * 공유 버튼(방장, 2.6 화면 6). 카카오 키가 있으면 카카오톡 공유를 앞에, '공유 문구 복사'를 뒤에 둔다.
 * 키가 없으면 복사만 보인다 (5.9 '텍스트 복사', 사람이 정함 2026-12-16 "저장소 변수").
 */
function Share({ studyId }: { studyId: number }) {
  const key = kakaoKey();
  return (
    <div className="share">
      {key === null ? null : <KakaoShare studyId={studyId} appKey={key} />}
      <ShareCopy studyId={studyId} />
    </div>
  );
}

/**
 * 카카오톡 공유 (5.9, S16 만들 것 5). 방장이 알림 → 이 버튼 → 단톡방 선택, 세 번 안에 끝낸다.
 * PC의 카카오 SDK는 누른 그 자리에서 공유 팝업을 열어야 막히지 않는다. 그래서 공유 카드와 SDK를 이 칸이 보일 때 미리 받고,
 * 누르면 기다리지 않고 보낸다. 미리 받은 카드가 오래된 현황이 되지 않게, 화면을 보는 동안 1분마다 다시 받는다
 * (탭이 뒤에 있으면 멈추고 돌아오면 받는다, 쿼리 기본값). 방장이 면제권을 쓰거나 취소해도 다시 받는다.
 * 받은 지 2분이 넘은 카드는 보내지 않는다. 알림을 누르면 열어 둔 이 창으로 돌아오므로(sw.js) 그 카드는 몇 시간 전 것일 수 있다.
 * 받지 못하면 버튼을 끄고 문구 복사를 안내한다.
 */
function KakaoShare({ studyId, appKey }: { studyId: number; appKey: string }) {
  const [openFailed, setOpenFailed] = useState(false);
  const sdk = useQuery({
    queryKey: ['kakao-sdk', appKey],
    queryFn: () => browser.loadKakao(appKey),
    staleTime: Infinity,
    gcTime: Infinity,
    // 막힌 스크립트는 다시 해도 막혀 있다. 창으로 돌아오면 다시 받는다
    retry: false,
  });
  const card = useQuery({
    queryKey: shareCardQueryKey(studyId),
    queryFn: async () => ({
      card: unwrap(
        await api.GET('/api/studies/{studyId}/share-card', { params: { path: { studyId }, query: { type: 'today' } } }),
      ),
      // 받은 시각. 카드의 나이를 화면의 시계(browser.now)로 잰다. 쿼리의 dataUpdatedAt은 Date.now로 적혀 시계가 둘이 된다
      receivedAt: browser.now(),
    }),
    // SDK를 불러오지 못하면 버튼을 켤 수 없으니 카드도 더 받지 않는다
    enabled: !sdk.isError,
    refetchInterval: SHARE_CARD_REFRESH_MS,
    // 카드의 나이는 그릴 때 잰다. 읽은 값이 바뀔 때만 다시 그리는 기본값이면 탭으로 돌아와 다시 받기 시작할 때 그리지 않아 버튼이 켜진 채 남는다
    notifyOnChangeProps: 'all',
  });
  const fresh = card.data !== undefined && browser.now() - card.data.receivedAt <= SHARE_CARD_MAX_AGE_MS;
  // 다시 받기가 실패한 카드는 옛 현황이라 보내지 않는다
  const ready = sdk.data !== undefined && fresh && !card.isError;
  return (
    <>
      <button
        type="button"
        className="button button-kakao"
        disabled={!ready}
        onClick={() => {
          if (sdk.data === undefined || card.data === undefined) {
            return;
          }
          // 화면을 다시 그리기 전에 눌렀을 수 있다(기기가 잠들었다 깬 직후 등). 누른 때 다시 재고, 오래됐으면 새로 받는다
          if (browser.now() - card.data.receivedAt > SHARE_CARD_MAX_AGE_MS) {
            void card.refetch({ cancelRefetch: false });
            return;
          }
          try {
            sdk.data.Share.sendDefault(kakaoTextTemplate(card.data.card));
            setOpenFailed(false);
          } catch {
            setOpenFailed(true);
          }
        }}
      >
        카카오톡으로 공유
      </button>
      {sdk.isError ? <p className="hint">카카오톡 공유를 불러오지 못했어요. 공유 문구를 복사해 주세요.</p> : null}
      {openFailed ? (
        <p className="hint" role="status">
          카카오톡 공유를 열지 못했어요. 공유 문구를 복사해 주세요.
        </p>
      ) : null}
      {card.isError ? (
        <div className="stack">
          <ErrorNotice error={card.error} fallback="공유 카드를 받지 못했어요. 다시 받아 주세요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void card.refetch();
              }}
              disabled={card.isFetching}
            >
              공유 카드 다시 받기
            </button>
          </div>
        </div>
      ) : null}
    </>
  );
}

/**
 * '공유 문구 복사'. 공유 카드의 `text`(5.9 '카드 예시' 세 줄)를 클립보드에 넣는다. 누를 때마다 지금 카드를 새로 받는다.
 * 카카오톡 공유가 안 되는 환경(오픈채팅방이 대상에 없는 경우 등, H-06)의 기본 경로다.
 */
function ShareCopy({ studyId }: { studyId: number }) {
  const [manual, setManual] = useState<string | null>(null);
  const share = useMutation({
    mutationFn: async () => {
      const card = unwrap(
        await api.GET('/api/studies/{studyId}/share-card', { params: { path: { studyId }, query: { type: 'today' } } }),
      );
      return { text: card.text, copied: await browser.copyText(card.text) };
    },
    onMutate: () => {
      setManual(null);
    },
    onSuccess: ({ text, copied }) => {
      // 보안 연결이 아니거나 권한이 없으면 클립보드를 쓸 수 없다. 그때는 칸을 보여 줘서 직접 복사하게 한다
      setManual(copied ? null : text);
    },
  });
  return (
    <>
      <button
        type="button"
        className="button button-quiet"
        onClick={() => {
          share.mutate();
        }}
        disabled={share.isPending}
      >
        공유 문구 복사
      </button>
      {share.isSuccess && share.data.copied ? (
        <p className="hint" role="status">
          복사했어요. 카톡방에 붙여 넣어 주세요.
        </p>
      ) : null}
      {manual !== null ? (
        <div className="field share-manual">
          <label htmlFor="share-text">공유 문구</label>
          <textarea
            id="share-text"
            readOnly
            rows={3}
            value={manual}
            onFocus={(event) => {
              event.target.select();
            }}
          />
          <p className="hint">칸을 눌러 선택한 뒤 복사해 주세요.</p>
        </div>
      ) : null}
      {share.isError ? <ErrorNotice error={share.error} fallback="공유 문구를 받지 못했어요. 다시 눌러 주세요." /> : null}
    </>
  );
}

/** 그날 센 풀이 중 최근 것 (서버가 50개까지, 수신 시각이 늦은 것부터). */
function RecentSolves({ day, timeZone }: { day: Day; timeZone: string }) {
  return (
    <section className="stack" aria-labelledby="recent-heading">
      <h2 id="recent-heading">최근 풀이</h2>
      {day.recentSolves.length === 0 ? (
        <p className="muted">아직 센 풀이가 없어요.</p>
      ) : (
        <ul className="solve-feed" aria-label="최근 풀이">
          {day.recentSolves.map((solve) => (
            <li key={`${String(solve.userId)}-${solve.platform}-${solve.problemNo}`} className="solve-feed-item">
              <span className="solve-feed-title">{problemTitle(solve.platform, solve.problemNo, solve.title)}</span>
              {solve.source === 'SELF_REPORT' ? <span className="badge badge-quiet">수동 인증</span> : null}
              <span className="solve-feed-who">{solve.login}</span>
              <span className="hint">{formatInstant(solve.receivedAt, timeZone)}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/**
 * 앞뒤 날로 가는 링크. 서버는 아직 오지 않은 날에 400을 주니 오늘에서는 다음 날 링크를 두지 않는다.
 * 오늘이 아닌 날은 지난 날이라 다음 날은 늘 오늘이거나 그 전이다.
 * 스터디를 만든 날 전도 400이라 만든 날(`firstStudyDay`)과 그 전에는 전날 링크를 두지 않는다 (api.md 4.4 스터디 상세).
 * 날짜는 yyyy-MM-dd라 글자 비교가 날짜 비교와 같다.
 */
function DayNav({ studyId, firstStudyDay, day }: { studyId: number; firstStudyDay: string; day: Day }) {
  const base = `/studies/${String(studyId)}`;
  const previous = addDays(day.studyDay, -1);
  const next = addDays(day.studyDay, 1);
  return (
    <nav className="day-nav" aria-label="다른 날">
      {day.studyDay > firstStudyDay ? <Link to={`${base}/days/${previous}`}>{`← ${formatStudyDay(previous)}`}</Link> : null}
      {day.today ? null : (
        <>
          <Link to={`${base}/today`}>오늘 현황으로</Link>
          <Link to={`${base}/days/${next}`}>{`${formatStudyDay(next)} →`}</Link>
        </>
      )}
    </nav>
  );
}
