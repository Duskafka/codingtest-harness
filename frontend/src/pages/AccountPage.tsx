import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { api, ApiError, unwrap } from '../api/client';
import type { AccountDeletedState } from '../auth/accountDeleted';
import { announceSignOut } from '../auth/signOutChannel';
import { endSession, fetchMe, meQueryKey, signOutKey, useMe } from '../auth/useMe';
import { ErrorNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { forgetDeletedAccount, pushEnableKey } from '../push/usePushDevice';
import { useStudyDetail } from '../studies/queries';

/** 내 계정 (`/account`): 계정 삭제 (DELETE /api/me, 5.16, api.md 4.4 '탈퇴'). */
export function AccountPage() {
  return (
    <RequireLogin title="내 계정" reason="내 계정은 로그인해야 볼 수 있어요.">
      <Account />
    </RequireLogin>
  );
}

function Account() {
  const me = useMe();
  if (!me.data) {
    return null;
  }
  return (
    <section className="page settings">
      <h1>내 계정</h1>
      <p>
        로그인한 GitHub 계정: <strong>{me.data.githubLogin}</strong>
      </p>
      <p>
        <Link to="/privacy">개인정보처리방침</Link>
      </p>
      <DeleteAccount />
    </section>
  );
}

/** 다른 멤버가 있는 스터디의 방장이라 삭제하지 못했다 (409 OWNS_STUDY). 먼저 방장을 넘길 스터디들을 함께 준다. */
class OwnsStudyError extends ApiError {
  readonly studyIds: number[];

  constructor(cause: ApiError, studyIds: number[]) {
    super(cause.status, cause.code, cause.detail);
    this.studyIds = studyIds;
  }
}

function studyIdsOf(body: unknown): number[] {
  const ids = (body as { studyIds?: unknown } | undefined)?.studyIds;
  return Array.isArray(ids) ? ids.filter((id): id is number => Number.isSafeInteger(id)) : [];
}

/** GitHub의 설치 목록. 삭제했지만 응답을 잃어 앱을 지웠는지 모를 때 안내한다. 서버가 주는 주소와 같다 (5.16). */
const INSTALLATIONS_URL = 'https://github.com/settings/installations';

/** 삭제됐는지 확인하지 못했다: 응답을 잃었고 내 정보도 다시 받지 못했다. */
class UnknownOutcomeError extends Error {}

/**
 * 계정을 삭제한다. GitHub App을 직접 지워야 하면 그 주소를, 아니면 null을 준다. 서버는 삭제를 커밋한 뒤에도 GitHub에 앱 삭제를 요청하느라
 * 답이 늦을 수 있다. 그사이 응답을 잃으면(연결 끊김, 5xx) 삭제하지 못했다고 단정하지 않고 내 정보를 다시 물어 가른다.
 */
async function deleteAccount(): Promise<string | null> {
  try {
    return await requestDeletion();
  } catch (error) {
    if (error instanceof ApiError && error.status < 500) {
      throw error;
    }
    let me;
    try {
      me = await fetchMe();
    } catch {
      throw new UnknownOutcomeError();
    }
    if (me === null) {
      return INSTALLATIONS_URL;
    }
    throw error;
  }
}

async function requestDeletion(): Promise<string | null> {
  const result = await api.DELETE('/api/me');
  if (!result.response.ok) {
    const error = ApiError.from(result.response, result.error);
    throw error.code === 'OWNS_STUDY' ? new OwnsStudyError(error, studyIdsOf(result.error)) : error;
  }
  return unwrap(result).githubApp?.manualRemovalUrl ?? null;
}

/**
 * 계정 삭제. 되돌릴 수 없어 한 번 더 묻는다. 삭제하면 서버가 로그아웃까지 하므로, 로그아웃처럼 이 탭과 다른 탭의 데이터를 지우고
 * 홈(랜딩)에서 결과를 알린다. 이 기기의 브라우저 구독은 삭제한 뒤에 해제한다. 먼저 해제하면 삭제를 거절당한 사람의 알림이 끊긴다.
 */
function DeleteAccount() {
  const [confirming, setConfirming] = useState(false);
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  // 로그아웃과 같은 까닭으로 알림 등록과 서로 막는다 (RootLayout, 사람이 정함 2026-12-14 "서로 막기")
  const enabling = useIsMutating({ mutationKey: pushEnableKey }) > 0;
  const signingOut = useIsMutating({ mutationKey: signOutKey }) > 0;
  const remove = useMutation({
    mutationKey: signOutKey,
    mutationFn: async () => {
      const manualRemovalUrl = await deleteAccount();
      await forgetDeletedAccount();
      return manualRemovalUrl;
    },
    onSuccess: async (manualRemovalUrl) => {
      await endSession(queryClient);
      announceSignOut();
      await navigate('/', { state: { accountDeleted: { manualRemovalUrl } } satisfies AccountDeletedState });
    },
    onError: (error) => {
      setConfirming(false);
      // 세션이 끝났거나 다른 탭에서 먼저 삭제했다. 내 정보를 다시 물어 로그인하지 않은 화면으로 바꾼다
      if (error instanceof ApiError && error.status === 401) {
        void queryClient.invalidateQueries({ queryKey: meQueryKey, exact: true });
      }
    },
  });
  return (
    <section className="settings-section" aria-labelledby="delete-account-heading">
      <h2 id="delete-account-heading">계정 삭제</h2>
      <p className="muted">모든 스터디에서 나가고 계정을 지워요.</p>
      {confirming ? (
        <div className="withdraw-confirm">
          <p>정말 삭제할까요? 삭제하면 되돌릴 수 없어요.</p>
          <ul>
            <li>혼자 남은 스터디와 혼자 쓰는 스터디는 바로 닫혀요. 남은 날은 판정하지 않아요.</li>
            <li>풀이 기록, 수동 인증, 연결한 저장소, 알림 설정과 기기, 디스코드 연결을 지워요.</li>
            <li>GitHub에 설치한 studybot 앱도 지워요. 저장소와 커밋은 그대로예요.</li>
            <li>판정과 정산 기록은 다른 멤버의 정산에 필요해서 남아요. 이름은 &apos;탈퇴한 사용자&apos;로 바뀌어요. 가입하고 삭제한 시각과 내가 다른 멤버의 정산에 쓴 메모도 남아요.</li>
            <li>GitHub가 보낸 커밋 알림의 원본은 14일, 백업은 30일, 보낸 알림 기록은 90일 안에 지워요.</li>
          </ul>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                // 다시 그리기 전에 눌렀을 수 있어 누른 때 한 번 더 본다 (로그아웃과 같음)
                if (queryClient.isMutating({ mutationKey: pushEnableKey }) > 0) {
                  return;
                }
                remove.mutate();
              }}
              disabled={signingOut || enabling}
            >
              {remove.isPending ? '삭제하는 중…' : '삭제하기'}
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                setConfirming(false);
              }}
              disabled={remove.isPending}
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
              remove.reset();
              setConfirming(true);
            }}
          >
            계정 삭제
          </button>
        </div>
      )}
      {remove.error instanceof OwnsStudyError ? (
        <OwnsStudyNotice error={remove.error} />
      ) : remove.error instanceof UnknownOutcomeError ? (
        <p className="notice notice-error" role="alert">
          삭제됐는지 확인하지 못했어요. 인터넷 연결을 확인하고 이 화면을 새로고침해 주세요.
        </p>
      ) : remove.isError ? (
        <ErrorNotice error={remove.error} fallback="계정을 삭제하지 못했어요. 잠시 뒤 다시 눌러 주세요." />
      ) : null}
    </section>
  );
}

function OwnsStudyNotice({ error }: { error: OwnsStudyError }) {
  return (
    <div className="notice notice-error stack" role="alert">
      <p>{error.detail ?? '다른 멤버가 있는 스터디의 방장이에요. 방장을 넘긴 뒤 계정을 삭제할 수 있어요.'}</p>
      {error.studyIds.length > 0 ? (
        <ul>
          {error.studyIds.map((studyId) => (
            <li key={studyId}>
              <OwnedStudyLink studyId={studyId} />
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

/** 방장을 넘기는 곳(스터디 설정)의 링크. 이름을 받기 전이나 받지 못하면 번호로 보여 준다. */
function OwnedStudyLink({ studyId }: { studyId: number }) {
  const study = useStudyDetail(studyId);
  return <Link to={`/studies/${String(studyId)}/settings`}>{study.data?.name ?? `스터디 ${String(studyId)}`}</Link>;
}
