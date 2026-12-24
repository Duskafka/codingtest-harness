import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { ErrorNotice, Loading, STALE_DETAIL, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { seasonPath } from '../seasons/queries';
import { statsPath } from '../stats/queries';
import { ClosingNotice, closingPhase } from '../studies/closing';
import { parseStudyId, studyQueryKey, useStudyDetail } from '../studies/queries';
import { RuleApplyNote, RuleSummary, UpcomingRules } from '../studies/RuleVersions';
import { formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { StudyNotFound } from '../studies/StudyNotFound';
import { myStudiesQueryKey } from './MyStudiesPage';

type Study = Schemas['StudyDetailResponse'];

const TITLE = '스터디 상세';

const MODE_LABEL: Record<Study['mode'], string> = { GROUP: '그룹 스터디', SOLO: '혼자 쓰기' };
const SEASON_STATUS_LABEL: Record<Study['season']['status'], string> = {
  SCHEDULED: '시작 전',
  ACTIVE: '진행 중',
  SETTLING: '정산 중',
  CLOSED: '끝남',
  CANCELLED: '시작 안 함',
};

/**
 * 스터디 상세 (`/studies/{id}`, product.md 2.6 화면 경로: 규칙 변경 알림이 가리킨다). 읽기 전용으로 지금 규칙과 예정된 변경(적용 시작일,
 * R2)을 보여 주고, 멤버는 여기서 스터디를 나간다 (사람이 정함 2026-12-12 "읽기 전용 상세 + 나가기"). 규칙을 바꾸는 곳은 설정(화면 9)이다.
 */
export function StudyDetailPage() {
  return (
    <RequireLogin title={TITLE} reason="스터디 정보는 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <StudyDetail />
    </RequireLogin>
  );
}

function StudyDetail() {
  const studyId = parseStudyId(useParams().studyId);
  const detail = useStudyDetail(studyId ?? 0, studyId !== null);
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
  if (detail.data === undefined) {
    return <Loading />;
  }
  return (
    <StudyDetailView
      study={detail.data}
      stale={detail.isRefetchError}
      onRetry={() => {
        void detail.refetch();
      }}
      retrying={detail.isFetching}
    />
  );
}

function StudyDetailView({
  study,
  stale,
  onRetry,
  retrying,
}: {
  study: Study;
  stale: boolean;
  onRetry: () => void;
  retrying: boolean;
}) {
  const owner = study.myRole === 'OWNER';
  const { season } = study;
  return (
    <section className="page study-detail">
      <div className="page-head">
        <div className="title-block">
          <p className="kicker">{TITLE}</p>
          <h1>{study.name}</h1>
        </div>
      </div>
      {stale ? <StaleNotice text={STALE_DETAIL} onRetry={onRetry} retrying={retrying} /> : null}
      <ClosingNotice study={study} />
      <ul className="study-facts">
        <li>{MODE_LABEL[study.mode]}</li>
        <li>{`${String(season.seq)}기 ${formatStudyDay(season.startDay)} ~ ${formatStudyDay(season.endDay)} · ${SEASON_STATUS_LABEL[season.status]}`}</li>
        <li>{`멤버 ${String(study.memberCount)}/${String(study.capacity)}명`}</li>
      </ul>
      <div className="actions">
        <Link className="button button-quiet" to={`/studies/${String(study.id)}/today`}>
          오늘 현황
        </Link>
        <Link className="button button-quiet" to={statsPath(study.id)}>
          기록
        </Link>
        <Link className="button button-quiet" to={`/studies/${String(study.id)}/settlement`}>
          정산
        </Link>
        <Link className="button button-quiet" to={seasonPath(study.id)}>
          기수 요약
        </Link>
        {owner ? (
          <Link className="button button-quiet" to={`/studies/${String(study.id)}/settings`}>
            스터디 설정
          </Link>
        ) : null}
      </div>
      <section className="stack" aria-labelledby="current-rule-heading">
        <h2 id="current-rule-heading">{study.status === 'CLOSED' ? '마지막 규칙' : '지금 규칙'}</h2>
        <RuleSummary rule={study.rule} />
        <p className="muted">{timeZoneNote(study.timezone)}</p>
      </section>
      {/* 닫는 중이거나 닫힌 스터디는 규칙을 바꿀 수 없고 예정된 변경도 쓰이지 않는다 (S23) */}
      {closingPhase(study) === 'OPEN' ? (
        <section className="stack" aria-labelledby="upcoming-rule-heading">
          <h2 id="upcoming-rule-heading">예정된 규칙 변경</h2>
          <UpcomingRules study={study} />
          <RuleApplyNote />
        </section>
      ) : null}
      <LeaveStudy study={study} />
    </section>
  );
}

/**
 * 스터디 나가기 (DELETE /api/studies/{id}/members/me, R14). 되돌릴 수 없어 한 번 더 묻는다. 방장은 위임한 뒤에만 나갈 수 있어
 * (서버 409) 버튼 대신 안내를 둔다. 나가면 그 스터디의 캐시를 지우고 홈(내 스터디)으로 간다.
 */
function LeaveStudy({ study }: { study: Study }) {
  const [confirming, setConfirming] = useState(false);
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const leave = useMutation({
    mutationFn: async () => {
      unwrap(await api.DELETE('/api/studies/{studyId}/members/me', { params: { path: { studyId: study.id } } }));
    },
    onSuccess: async () => {
      // 먼저 화면을 떠나 이 화면의 조회가 멤버가 아닌 스터디를 다시 부르지 않게 한다
      await navigate('/', { replace: true });
      queryClient.removeQueries({ queryKey: studyQueryKey(study.id) });
      await queryClient.invalidateQueries({ queryKey: myStudiesQueryKey });
    },
    onError: () => {
      setConfirming(false);
    },
  });
  return (
    <section className="stack" aria-labelledby="leave-heading">
      <h2 id="leave-heading">스터디 나가기</h2>
      {study.myRole === 'OWNER' ? (
        <p className="muted">
          {study.mode === 'SOLO'
            ? '혼자 쓰기 스터디는 방장 한 명뿐이라 나갈 수 없어요.'
            : '방장은 스터디 설정에서 다른 멤버에게 방장을 넘긴 뒤에 나갈 수 있어요.'}
        </p>
      ) : confirming ? (
        <div className="withdraw-confirm">
          <p>정말 나갈까요? 나간 뒤에 푼 문제는 세지 않아요. 오늘이 판정하는 날이면 나가기 전까지 센 풀이로 판정해요. 다시 들어오려면 초대 링크가 필요해요.</p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                leave.mutate();
              }}
              disabled={leave.isPending}
            >
              나가기
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                setConfirming(false);
              }}
              disabled={leave.isPending}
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
              leave.reset();
              setConfirming(true);
            }}
          >
            스터디 나가기
          </button>
        </div>
      )}
      {leave.isError ? <ErrorNotice error={leave.error} fallback="스터디를 나가지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
    </section>
  );
}
