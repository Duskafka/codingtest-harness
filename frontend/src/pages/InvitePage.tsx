import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useLocation } from 'react-router';
import { ApiError, api, LOGIN_URL, unwrap, type Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { savePendingInvite } from '../invite/pendingInvite';
import { myStudiesQueryKey } from './MyStudiesPage';
import { RECEIVED_INFO } from './LandingPage';
import { formatInstant, formatStudyDay, ruleLines } from '../studies/ruleText';

/**
 * 초대 수락 (화면 4, product.md 2.6): 스터디 이름, 규칙 요약(예정된 변경 포함), 가입. 규칙을 가입 전에 보여 줘 분쟁을 줄인다 (5.1).
 * 주소는 `/invite#토큰`이다. 토큰은 # 뒤라 서버 접속 기록에 남지 않는다 (사람이 정함 2026-12-06).
 */
export function InvitePage() {
  const token = decodeURIComponent(useLocation().hash.replace(/^#/, ''));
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
  return <Invitation token={token} />;
}

function Invitation({ token }: { token: string }) {
  const me = useMe();
  const preview = useQuery({
    queryKey: ['invitation', token],
    queryFn: async () =>
      unwrap(await api.GET('/api/invitations/{token}', { params: { path: { token } } })),
  });
  const queryClient = useQueryClient();
  const accept = useMutation({
    mutationFn: async () =>
      unwrap(await api.POST('/api/invitations/{token}/accept', { params: { path: { token } } })),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
  });

  if (accept.isSuccess) {
    return <Joined accepted={accept.data} />;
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
        {invitation.study.timezone === 'Asia/Seoul' ? '시각은 한국 시간 기준이에요.' : `시각은 ${invitation.study.timezone} 기준이에요.`}{' '}
        이 초대는 {formatInstant(invitation.expiresAt)}까지 쓸 수 있어요.
      </p>
      {me.data ? (
        <div className="actions">
          <button
            type="button"
            className="button button-primary button-large"
            onClick={() => {
              accept.mutate();
            }}
            disabled={accept.isPending}
          >
            가입하기
          </button>
          {accept.isError ? <ErrorNotice error={accept.error} fallback="가입하지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
        </div>
      ) : me.isPending ? null : (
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

/** 가입 완료. 다음은 GitHub 연결이다 (5.1 '가입 완료, GitHub 연결 안내로 이동', 화면 5 주소 /github, 사람이 정함 2026-12-06). */
function Joined({ accepted }: { accepted: Schemas['AcceptInvitationResponse'] }) {
  return (
    <section className="page">
      <h1>가입했어요</h1>
      <p>{formatStudyDay(accepted.judgedFrom)}부터 판정해요. 가입한 날은 판정하지 않아요.</p>
      <p className="muted">풀이를 자동으로 인증하려면 GitHub 풀이 레포를 연결해요.</p>
      <div className="actions">
        <Link to="/github" className="button button-primary">
          다음: GitHub 연결
        </Link>
        <Link to={`/studies/${String(accepted.studyId)}/today`} className="button button-quiet">
          오늘 현황 보기
        </Link>
      </div>
    </section>
  );
}
