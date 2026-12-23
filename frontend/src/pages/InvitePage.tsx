import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useLocation } from 'react-router';
import { ApiError, api, LOGIN_URL, unwrap, type Schemas } from '../api/client';
import { isLoginUnknown, useMe } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { LoginCheckFailed } from '../components/RequireLogin';
import { savePendingInvite } from '../invite/pendingInvite';
import { PushOptIn } from '../push/PushOptIn';
import { myStudiesQueryKey } from './MyStudiesPage';
import { RECEIVED_INFO } from './LandingPage';
import { formatInstant, formatStudyDay, ruleLines, timeZoneNote } from '../studies/ruleText';

/**
 * 초대 수락 (화면 4, product.md 2.6): 스터디 이름, 규칙 요약(예정된 변경 포함), 가입. 규칙을 가입 전에 보여 줘 분쟁을 줄인다 (5.1).
 * 주소는 `/invite#토큰`이다 (사람이 정함 2026-12-06). 화면 요청에는 토큰이 없고, 토큰을 경로에 싣는 미리보기·수락 API는
 * Nginx 접속 기록에서 뺀다 (invite/pendingInvite.ts invitePath).
 */
export function InvitePage() {
  const token = tokenOf(useLocation().hash);
  if (token === '') {
    return (
      <section className="page">
        <h1>초대</h1>
        <p className="notice notice-error" role="alert">
          초대 링크가 올바르지 않아요. 받은 링크를 그대로 열어 주세요.
        </p>
      </section>
    );
  }
  // 같은 탭에서 다른 초대(#토큰)를 열면 가입 상태를 새로 시작한다. 같은 초대의 미리보기 재조회에는 상태를 그대로 둔다
  return <Invitation key={token} token={token} />;
}

/** 이미 멤버인지 볼 내 스터디 수. 서버 페이지 크기 최대값이다. 이보다 많이 가입했으면 넘친 스터디는 새 가입 화면으로 보인다 */
const MY_STUDY_IDS_LIMIT = 50;

/** 수락 전에 내 목록을 기다리는 최대 시간. 넘기면 목록을 모르는 것으로 보고(새 가입 화면) 수락한다. 목록 API가 느리거나 멈춰도 가입은 막히지 않는다 */
const MY_STUDY_IDS_WAIT_MS = 2000;

/** 주소의 # 뒤 토큰. 퍼센트 인코딩이 깨졌으면 빈 값(올바르지 않은 링크)이다. */
function tokenOf(hash: string): string {
  try {
    return decodeURIComponent(hash.replace(/^#/, ''));
  } catch {
    return '';
  }
}

function Invitation({ token }: { token: string }) {
  const me = useMe();
  const preview = useQuery({
    queryKey: ['invitation', token],
    queryFn: async () =>
      unwrap(await api.GET('/api/invitations/{token}', { params: { path: { token } } })),
    // 서버가 미리보기를 초대 링크를 연 횟수로 센다 (S24, product.md 2.5). 탭으로 돌아오거나 네트워크가 다시 붙을 때 또 부르지 않는다
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
  const queryClient = useQueryClient();
  const accept = useMutation({
    // 결과에 수락할 때의 기수 시작일과 수락 전 내 목록으로 가른 값을 담는다. 수락 뒤 미리보기(초대를 다 썼거나 만료)나
    // 내 목록을 다시 불러와도 이 값으로 그린다
    mutationFn: async (seasonStartDay: string) => {
      // 수락은 멱등이라 응답만으로는 새 가입과 이미 멤버를 가르지 못한다. 수락 직전 내 목록으로 가른다 (사람이 정함 2026-12-06)
      const idsBeforeJoin = await myStudyIdsBeforeJoin();
      const accepted = unwrap(await api.POST('/api/invitations/{token}/accept', { params: { path: { token } } }));
      return { accepted, seasonStartDay, alreadyMember: idsBeforeJoin?.includes(accepted.studyId) ?? false };
    },
    onSuccess: () => {
      // 내 스터디 화면이 새 목록을 받게 한다. 가입 완료 화면은 이 재조회를 기다리지 않는다
      void queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
  });

  if (accept.isSuccess) {
    return <Joined {...accept.data} />;
  }
  if (preview.isPending) {
    return <Loading />;
  }
  if (preview.isError) {
    return (
      <section className="page">
        <h1>초대</h1>
        <PreviewError error={preview.error} />
      </section>
    );
  }
  const invitation = preview.data;
  return (
    <section className="page invite">
      <p className="muted">스터디 초대</p>
      <h1>{invitation.study.name}</h1>
      <RuleSummary rule={invitation.rule} />
      <p>
        {String(invitation.season.seq)}기 {formatStudyDay(invitation.season.startDay)} ~{' '}
        {formatStudyDay(invitation.season.endDay)}
      </p>
      {invitation.upcomingRules.length > 0 ? (
        <div className="upcoming">
          <h2>예정된 규칙 변경</h2>
          {invitation.upcomingRules.map((upcoming) => (
            <div key={upcoming.effectiveFrom}>
              <p className="upcoming-from">{formatStudyDay(upcoming.effectiveFrom)}부터</p>
              <RuleSummary rule={upcoming.rule} />
            </div>
          ))}
        </div>
      ) : null}
      <p className="muted">
        {timeZoneNote(invitation.study.timezone)}{' '}
        이 초대는 {formatInstant(invitation.expiresAt, invitation.study.timezone)}까지 쓸 수 있어요.
      </p>
      {me.data ? (
        <div className="actions">
          <button
            type="button"
            className="button button-primary button-large"
            onClick={() => {
              accept.mutate(invitation.season.startDay);
            }}
            disabled={accept.isPending}
          >
            가입하기
          </button>
          {accept.isError ? <ErrorNotice error={accept.error} fallback="가입하지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
        </div>
      ) : me.isPending ? null : isLoginUnknown(me) ? (
        // 로그인 여부를 모르면 로그인 버튼 대신 다시 시도를 보여 준다. 미리보기는 공개라 그대로 둔다 (PR #65 리뷰)
        <LoginCheckFailed me={me} />
      ) : (
        <div className="actions">
          <a
            className="button button-primary button-large"
            href={LOGIN_URL}
            onClick={() => {
              savePendingInvite(token);
            }}
          >
            GitHub로 로그인하고 가입하기
          </a>
          <p className="landing-consent">
            받는 정보: {RECEIVED_INFO}뿐이에요. <Link to="/privacy">개인정보처리방침</Link>
          </p>
        </div>
      )}
    </section>
  );
}

/**
 * 수락 직전 내 스터디 목록 첫 페이지의 id. 가입하기를 누를 때마다 새로 받는다. 화면을 연 뒤 다른 기기에서 그 스터디를
 * 나갔다가 다시 가입하는 경우도 새 가입으로 가르기 위해서다 (사람이 정함 2026-12-06 "누를 때마다 새로 받기").
 * 못 받거나(실패, 다시 시도하지 않음) MY_STUDY_IDS_WAIT_MS 안에 오지 않으면 모른다(undefined, 새 가입으로 본다).
 */
async function myStudyIdsBeforeJoin(): Promise<readonly number[] | undefined> {
  const controller = new AbortController();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const giveUp = new Promise<undefined>((resolve) => {
    timer = setTimeout(() => {
      controller.abort();
      resolve(undefined);
    }, MY_STUDY_IDS_WAIT_MS);
  });
  const ids = api
    .GET('/api/studies', { params: { query: { page: 0, size: MY_STUDY_IDS_LIMIT } }, signal: controller.signal })
    .then((result) => unwrap(result).content.map((study) => study.id))
    .catch(() => undefined);
  try {
    return await Promise.race([ids, giveUp]);
  } finally {
    clearTimeout(timer);
  }
}

function RuleSummary({ rule }: { rule: Schemas['RulePreview'] }) {
  return (
    <ul className="rule-lines">
      {ruleLines(rule).map((line) => (
        <li key={line}>{line}</li>
      ))}
    </ul>
  );
}

function PreviewError({ error }: { error: unknown }) {
  if (error instanceof ApiError && error.status === 404) {
    return (
      <p className="notice notice-error" role="alert">
        초대 링크를 찾을 수 없어요. 받은 링크를 다시 확인해 주세요.
      </p>
    );
  }
  // 410: 만료·철회·다 씀·닫힌 스터디. 서버 안내를 그대로 보여 준다
  return <ErrorNotice error={error} fallback="초대를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />;
}

/**
 * 가입 완료. 다음은 GitHub 연결이다 (5.1 '가입 완료, GitHub 연결 안내로 이동', 화면 5 주소 /github, 사람이 정함 2026-12-06).
 * 판정 시작일은 judgedFrom(가입 다음 스터디 일, R14)과 미리보기의 기수 시작일(시작 전이면 1기) 중 늦은 날이다. 1기 시작 전 날은
 * 기수 밖이라 판정하지 않는다 (R9, 사람이 정함 2026-12-06 "judgedFrom과 기수 시작일 중 늦은 날").
 */
function Joined({
  accepted,
  seasonStartDay,
  alreadyMember,
}: {
  accepted: Schemas['AcceptInvitationResponse'];
  seasonStartDay: string;
  alreadyMember: boolean;
}) {
  const me = useMe();
  if (accepted.myRole === 'OWNER') {
    // 수락은 멱등이라 방장이 자기 링크를 열어 눌러도 200이다 (5.1)
    return (
      <section className="page">
        <h1>이미 방장인 스터디예요</h1>
        <p className="muted">이 링크를 스터디 카톡방에 공유하면 멤버가 가입해요.</p>
        <p>
          <Link to={`/studies/${String(accepted.studyId)}/today`} className="button button-quiet">
            오늘 현황 보기
          </Link>
        </p>
      </section>
    );
  }
  if (alreadyMember) {
    // 이미 멤버면 judgedFrom은 처음 가입 때 값이라 판정 시작일을 다시 알리지 않는다 (사람이 정함 2026-12-06)
    return (
      <section className="page">
        <h1>이미 가입한 스터디예요</h1>
        <p className="muted">지금처럼 계속 참여하면 돼요.</p>
        <p>
          <Link to={`/studies/${String(accepted.studyId)}/today`} className="button button-quiet">
            오늘 현황 보기
          </Link>
        </p>
      </section>
    );
  }
  const firstJudgedDay = accepted.judgedFrom > seasonStartDay ? accepted.judgedFrom : seasonStartDay;
  return (
    <section className="page">
      <h1>가입했어요</h1>
      <p>{formatStudyDay(firstJudgedDay)}부터 판정해요. 가입한 날은 판정하지 않아요.</p>
      <p className="muted">풀이를 자동으로 인증하려면 GitHub 풀이 레포를 연결해요.</p>
      <div className="actions">
        <Link to="/github" className="button button-primary">
          다음: GitHub 연결
        </Link>
        <Link to={`/studies/${String(accepted.studyId)}/today`} className="button button-quiet">
          오늘 현황 보기
        </Link>
      </div>
      {/* 가입한 직후, 이유가 분명할 때 알림 권한을 묻는다 (5.8, 사람이 정함 2026-12-14 "가입 완료·만든 직후에 버튼 칸") */}
      {me.data ? <PushOptIn userId={me.data.id} /> : null}
    </section>
  );
}
