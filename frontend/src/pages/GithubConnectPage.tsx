import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type InfiniteData } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { api, unwrap, type Schemas } from '../api/client';
import { browser } from '../browser';
import { ErrorNotice, Loading } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { isBackFromGithubSetup } from '../github/setupReturn';
import { formatInstant } from '../studies/ruleText';

type Repositories = Schemas['RepositoriesResponse'];
type LinkedRepository = Schemas['LinkedRepositoryResponse'];
type Solve = Schemas['MySolveResponse'];

/**
 * 레포 목록 한 페이지의 크기. 서버 최대값(GitHub per_page 최대)이다. 서버는 목록 전체가 첫 페이지에 다 보일 때만 빠진 연결 레포를
 * 끊으므로(5.2 처리 순서 4, 사람이 정함 2026-11-23) 크게 받아 그 판단이 레포 100개까지 되게 한다.
 */
export const REPOSITORY_PAGE_SIZE = 100;

/**
 * 서버가 목록으로 보여 주고 고르게 하는 레포 수 (앞에서부터, 서버 GithubConnectionService.MAX_VISIBLE_REPOSITORIES).
 * 서버는 이 범위를 넘는 페이지를 400으로 거절하므로 화면은 여기서 더 보기를 멈춘다 (PR #65 리뷰).
 */
const MAX_VISIBLE_REPOSITORIES = 1000;

export const repositoriesQueryKey = ['github', 'repositories'] as const;

const recentSolvesQueryKey = ['me', 'solves', 'recent'] as const;

/** 설치하고 돌아온 뒤 설치를 다시 확인하는 간격과 최대 시간 (사람이 정함 2026-12-06 "3초마다 최대 1분 자동"). */
const SETUP_POLL_INTERVAL_MS = 3000;
const SETUP_POLL_LIMIT_MS = 60_000;

/** 테스트 커밋 확인에 쓸 내 풀이 수. 최근 것부터 이만큼 받아 GitHub로 받은 것만 {@link RECENT_COMMITS_SHOWN}개까지 보여 준다. */
const RECENT_SOLVES_FETCHED = 20;
const RECENT_COMMITS_SHOWN = 5;

/** 백준허브 (references.md [S41]). */
const BAEKJOONHUB_URL = 'https://github.com/BaekjoonHub/BaekjoonHub';

const PLATFORM_NAMES: Record<string, string> = { BOJ: '백준', PROGRAMMERS: '프로그래머스', LEETCODE: 'LeetCode' };

/**
 * GitHub 연결 (화면 5, product.md 2.6): 단계 안내(백준허브 → 레포 → App 설치), 연결 상태, 테스트 커밋 확인 (5.2).
 * 연결은 서명된 웹훅이 하고, 화면은 레포 목록 API(`GET /api/me/github/repositories`)로 상태만 보여 준다.
 */
export function GithubConnectPage() {
  return (
    <RequireLogin title="GitHub 연결" reason="풀이 레포를 연결하려면 먼저 로그인해요.">
      <GithubConnect />
    </RequireLogin>
  );
}

function GithubConnect() {
  // 설치하고 돌아왔으면(홈이 라우터 상태로 알려 줌) 웹훅이 설치를 알릴 때까지 3초마다, 1분까지 다시 확인한다 (5.2 '웹훅 처리 완료까지 폴링')
  const location = useLocation();
  const navigate = useNavigate();
  const [backFromSetup] = useState(() => isBackFromGithubSetup(location.state));
  const [polling, setPolling] = useState(backFromSetup);
  // 받은 표시는 지운다. 새로 고침이나 뒤로 가기로 다시 열 때는 설치하고 돌아온 것이 아니므로 자동 확인을 하지 않는다
  useEffect(() => {
    if (isBackFromGithubSetup(location.state)) {
      void navigate(location.pathname, { replace: true, state: null });
    }
  }, [location.state, location.pathname, navigate]);
  useEffect(() => {
    if (!polling) {
      return;
    }
    const timer = setTimeout(() => {
      setPolling(false);
    }, SETUP_POLL_LIMIT_MS);
    return () => {
      clearTimeout(timer);
    };
  }, [polling]);

  const repositories = useInfiniteQuery({
    queryKey: repositoriesQueryKey,
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/api/me/github/repositories', {
          params: { query: { page: pageParam, size: REPOSITORY_PAGE_SIZE } },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => {
      const next = last.repositories.page.number + 1;
      return next < last.repositories.page.totalPages && withinVisibleLimit(next) ? next : undefined;
    },
    refetchInterval: (query) => (polling && !query.state.data?.pages[0]?.installation ? SETUP_POLL_INTERVAL_MS : false),
  });

  const queryClient = useQueryClient();
  const [choosing, setChoosing] = useState(false);
  const link = useMutation({
    mutationFn: async (repoId: number) =>
      unwrap(await api.PUT('/api/me/linked-repository', { body: { repoId } })),
    onSuccess: async (linked) => {
      // 고른 레포를 목록에 바로 반영한다. 목록을 다시 받으면 GitHub를 또 부르므로 다시 받지 않는다.
      // 연결 전에 시작한 목록 조회가 늦게 와서 이전 연결로 덮어쓰지 않게 먼저 멈춘다 (PR #65 리뷰)
      await queryClient.cancelQueries({ queryKey: repositoriesQueryKey });
      queryClient.setQueryData<InfiniteData<Repositories>>(repositoriesQueryKey, (old) => old && withLink(old, linked));
      void queryClient.invalidateQueries({ queryKey: recentSolvesQueryKey });
      setChoosing(false);
    },
  });

  const pages = repositories.data?.pages ?? [];
  const first = pages[0];
  let body;
  if (repositories.isPending) {
    body = <Loading />;
  } else if (first === undefined) {
    body = (
      <>
        <ErrorNotice error={repositories.error} fallback="연결 상태를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요." />
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void repositories.refetch();
            }}
            disabled={repositories.isFetching}
          >
            다시 시도
          </button>
        </div>
      </>
    );
  } else if (!first.installation) {
    body = (
      <NotInstalled
        notice={first.notice}
        setup={polling ? 'checking' : backFromSetup ? 'notYet' : null}
        rechecking={repositories.isFetching}
        onRecheck={() => {
          void repositories.refetch();
        }}
      />
    );
  } else if (first.installation.status !== 'ACTIVE' || first.linkedRepository?.status === 'SUSPENDED') {
    body = <Suspended linked={first.linkedRepository ?? null} />;
  } else if (first.linkedRepository && !choosing) {
    body = (
      <Connected
        linked={first.linkedRepository}
        guide={link.isSuccess ? link.data.guide : null}
        onChange={() => {
          link.reset();
          setChoosing(true);
        }}
      />
    );
  } else {
    body = (
      <ChooseRepository
        notice={first.notice}
        choices={pages.flatMap((page) => page.repositories.content)}
        hasMore={repositories.hasNextPage}
        cutAtLimit={!repositories.hasNextPage && first.repositories.page.totalElements > MAX_VISIBLE_REPOSITORIES}
        loadingMore={repositories.isFetchingNextPage}
        loadMoreFailed={repositories.isFetchNextPageError}
        onLoadMore={() => {
          void repositories.fetchNextPage();
        }}
        linking={link.isPending}
        linkError={link.isError ? link.error : null}
        onLink={(repoId) => {
          link.mutate(repoId);
        }}
        onCancel={
          first.linkedRepository
            ? () => {
                link.reset();
                setChoosing(false);
              }
            : null
        }
      />
    );
  }

  return (
    <section className="page github">
      <h1>GitHub 연결</h1>
      <p className="muted">풀이 레포를 연결하면 커밋할 때마다 자동으로 인증돼요.</p>
      {body}
    </section>
  );
}

/** 이 페이지가 서버가 보여 주는 범위 안에 있는지 (서버: (page + 1) × size ≤ 1000). */
function withinVisibleLimit(page: number): boolean {
  return (page + 1) * REPOSITORY_PAGE_SIZE <= MAX_VISIBLE_REPOSITORIES;
}

function withLink(data: InfiniteData<Repositories>, linked: Schemas['LinkResponse']): InfiniteData<Repositories> {
  const linkedRepository: LinkedRepository = {
    repoId: linked.repoId,
    fullName: linked.fullName,
    defaultBranch: linked.defaultBranch,
    status: linked.status,
  };
  return {
    ...data,
    pages: data.pages.map((page) => ({
      ...page,
      linkedRepository,
      repositories: {
        ...page.repositories,
        content: page.repositories.content.map((repo) => ({ ...repo, linked: repo.repoId === linked.repoId })),
      },
    })),
  };
}

/** 설치 주소는 누를 때 받는다. 서명된 1회용 state가 붙어 있어 미리 받아 두면 만료되거나 다른 탭과 겹친다 (5.2). */
function InstallButton({ label }: { label: string }) {
  const install = useMutation({
    mutationFn: async () => unwrap(await api.GET('/api/github/install-url')),
    onSuccess: ({ url }) => {
      browser.assign(url);
    },
  });
  return (
    <div className="actions">
      <button
        type="button"
        className="button button-primary"
        onClick={() => {
          install.mutate();
        }}
        disabled={install.isPending}
      >
        {label}
      </button>
      {install.isError ? (
        <ErrorNotice error={install.error} fallback="설치 주소를 받지 못했어요. 잠시 뒤 다시 눌러 주세요." />
      ) : null}
    </div>
  );
}

function NotInstalled({
  notice,
  setup,
  rechecking,
  onRecheck,
}: {
  notice: string;
  setup: 'checking' | 'notYet' | null;
  rechecking: boolean;
  onRecheck: () => void;
}) {
  return (
    <>
      {setup === 'checking' ? (
        <p className="notice" role="status" aria-busy="true">
          GitHub에서 설치를 확인하는 중이에요. 잠시만 기다려 주세요.
        </p>
      ) : null}
      {setup === 'notYet' ? (
        <div className="notice notice-warn stack" role="status">
          <p>아직 설치를 확인하지 못했어요. GitHub에서 설치를 마쳤다면 잠시 뒤 다시 확인해 주세요.</p>
          <div className="actions">
            <button type="button" className="button button-quiet" onClick={onRecheck} disabled={rechecking}>
              다시 확인
            </button>
          </div>
        </div>
      ) : null}
      <ol className="connect-steps">
        <li>
          <h2>백준허브 설치</h2>
          <p>
            백준허브(BaekjoonHub) 같은 확장은 문제를 풀 때마다 풀이를 GitHub 레포에 커밋해 줘요. 아직 쓰지 않는다면 먼저
            설치하고 풀이를 올릴 레포를 정해요.
          </p>
          <p>
            <a href={BAEKJOONHUB_URL} target="_blank" rel="noopener noreferrer">
              백준허브 안내 보기
            </a>
          </p>
        </li>
        <li>
          <h2>풀이 레포 정하기</h2>
          <p>백준허브가 커밋하는 개인 계정의 레포 하나를 풀이 레포로 써요. 한 사람에 레포 하나만 연결해요.</p>
          <p className="hint">{notice}</p>
        </li>
        <li>
          <h2>GitHub App 설치</h2>
          <p>
            설치 화면에서 &lsquo;Only select repositories&rsquo;를 고르고 풀이 레포만 선택해요. 레포를 하나만 고르면 바로
            연결돼요.
          </p>
          <InstallButton label="GitHub App 설치하기" />
        </li>
      </ol>
      <p className="muted">자동 업로드 확장을 쓰지 않으면 수동 인증으로도 시작할 수 있어요.</p>
    </>
  );
}

/** 설치나 연결이 정지됐다. 정지가 풀릴 때까지는 수동 인증으로 안내한다 (5.2 처리 순서 4). */
function Suspended({ linked }: { linked: LinkedRepository | null }) {
  return (
    <div className="notice notice-warn stack" role="status">
      <p>GitHub App 설치가 정지돼 있어요. GitHub 설정에서 정지를 풀면 다시 자동으로 인증돼요.</p>
      {linked ? (
        <p>
          연결한 레포: <strong>{linked.fullName}</strong>
        </p>
      ) : null}
      <p>그동안은 내 풀이에서 수동 인증으로 인증해 주세요.</p>
    </div>
  );
}

function ChooseRepository({
  notice,
  choices,
  hasMore,
  cutAtLimit,
  loadingMore,
  loadMoreFailed,
  onLoadMore,
  linking,
  linkError,
  onLink,
  onCancel,
}: {
  notice: string;
  choices: Schemas['RepositoryResponse'][];
  hasMore: boolean;
  cutAtLimit: boolean;
  loadingMore: boolean;
  loadMoreFailed: boolean;
  onLoadMore: () => void;
  linking: boolean;
  linkError: unknown;
  onLink: (repoId: number) => void;
  onCancel: (() => void) | null;
}) {
  if (choices.length === 0 && !hasMore) {
    // 설치는 했지만 GitHub App에 고른 레포가 없다 ('고른 레포'에서 모두 뺐거나 레포 없이 설치함)
    return (
      <div className="notice notice-warn stack" role="status">
        <p>설치한 GitHub App에 고른 레포가 없어요. GitHub에서 풀이 레포를 더해 주세요.</p>
        <InstallButton label="GitHub에서 레포 고르기" />
      </div>
    );
  }
  return (
    <section className="stack" aria-labelledby="choose-repository">
      <h2 id="choose-repository">풀이 레포 고르기</h2>
      <p>백준허브가 커밋하는 레포 하나를 골라요. 한 사람에 레포 하나만 연결해요.</p>
      <p className="hint">{notice}</p>
      <ul className="repo-list">
        {choices.map((repo) => (
          <li key={repo.repoId} className="repo">
            <div className="repo-main">
              <span className="repo-name">{repo.fullName}</span>
              <span className="hint">
                기본 브랜치 {repo.defaultBranch}
                {repo.private ? <span className="badge badge-quiet">비공개</span> : null}
              </span>
            </div>
            {repo.linked ? (
              <span className="status status-good">연결됨</span>
            ) : (
              <button
                type="button"
                className="button button-quiet"
                aria-label={`${repo.fullName} 연결`}
                onClick={() => {
                  onLink(repo.repoId);
                }}
                disabled={linking}
              >
                연결
              </button>
            )}
          </li>
        ))}
      </ul>
      {hasMore ? (
        <div className="more">
          <button type="button" className="button button-quiet" onClick={onLoadMore} disabled={loadingMore}>
            더 보기
          </button>
          {loadMoreFailed && !loadingMore ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
      {cutAtLimit ? (
        <p className="hint">
          레포 목록은 앞의 {MAX_VISIBLE_REPOSITORIES.toLocaleString('ko-KR')}개까지 볼 수 있어요. 풀이 레포가 보이지 않으면
          GitHub App 설정에서 풀이 레포만 골라 주세요.
        </p>
      ) : null}
      {linkError ? <ErrorNotice error={linkError} fallback="레포를 연결하지 못했어요. 잠시 뒤 다시 눌러 주세요." /> : null}
      {onCancel ? (
        <div className="actions">
          {/* 연결 요청 중에는 서버에서 이미 바뀌었을 수 있어 취소처럼 보이는 동작을 막는다 (PR #65 리뷰) */}
          <button type="button" className="button button-quiet" onClick={onCancel} disabled={linking}>
            그대로 두기
          </button>
        </div>
      ) : null}
    </section>
  );
}

function Connected({
  linked,
  guide,
  onChange,
}: {
  linked: LinkedRepository;
  guide: string | null;
  onChange: () => void;
}) {
  return (
    <>
      <div className="connected">
        <span className="status status-good">연결됨</span>
        <p className="repo-name">{linked.fullName}</p>
        <p className="muted">기본 브랜치 {linked.defaultBranch}에 올라온 커밋으로 인증해요.</p>
        <div className="actions">
          <button type="button" className="button button-quiet" onClick={onChange}>
            레포 바꾸기
          </button>
        </div>
      </div>
      {guide ? (
        <p className="notice notice-good" role="status">
          {guide}
        </p>
      ) : null}
      <TestCommits />
    </>
  );
}

/**
 * 테스트 커밋 확인 (2.5 '연결 직후 테스트 커밋 확인 화면'). push 웹훅으로 받은 최근 풀이를 보여 준다. 문제를 알아보지 못한 커밋은
 * 확인 대기로 보이고, 내 풀이(화면 7)에서 문제를 지정한다 (사람이 정함 2026-12-06 "내 풀이 최근 기록 보여 주기").
 */
function TestCommits() {
  const solves = useQuery({
    queryKey: recentSolvesQueryKey,
    queryFn: async () =>
      unwrap(await api.GET('/api/me/solves', { params: { query: { size: RECENT_SOLVES_FETCHED } } })),
    select: (page) => page.content.filter((solve) => solve.source === 'GITHUB').slice(0, RECENT_COMMITS_SHOWN),
  });
  return (
    <section className="stack" aria-labelledby="test-commits">
      <div className="section-head">
        <h2 id="test-commits">테스트 커밋 확인</h2>
        <button
          type="button"
          className="button button-quiet"
          onClick={() => {
            void solves.refetch();
          }}
          disabled={solves.isFetching}
        >
          다시 확인
        </button>
      </div>
      <p className="muted">GitHub에서 받은 최근 커밋이에요. 이 레포의 기본 브랜치에 커밋하면 여기에 떠요.</p>
      {solves.isPending ? (
        <Loading />
      ) : solves.isError ? (
        <ErrorNotice error={solves.error} fallback="받은 커밋을 불러오지 못했어요. 다시 확인을 눌러 주세요." />
      ) : solves.data.length === 0 ? (
        <div className="empty">
          <p>아직 받은 커밋이 없어요.</p>
          <p className="muted">백준허브로 한 문제를 풀어 커밋하면 여기에 떠요.</p>
        </div>
      ) : (
        <ul className="commit-list" aria-label="최근 받은 커밋">
          {solves.data.map((solve) => (
            <li key={solve.id} className="commit">
              <div className="commit-head">
                <span className="commit-title">{solveTitle(solve)}</span>
                <SolveStatus status={solve.status} />
              </div>
              <span className="hint">{formatInstant(solve.receivedAt)}</span>
              {solve.status === 'PENDING_IDENTIFICATION' ? (
                <p className="hint">문제를 알아보지 못했어요. 내 풀이에서 문제를 지정하면 인증돼요.</p>
              ) : null}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function solveTitle(solve: Solve): string {
  if (solve.platform && solve.problemNo) {
    const platform = PLATFORM_NAMES[solve.platform] ?? solve.platform;
    return [platform, solve.problemNo, solve.title].filter(Boolean).join(' ');
  }
  return solve.rawPath ?? '문제를 알아보지 못한 커밋';
}

function SolveStatus({ status }: { status: Solve['status'] }) {
  switch (status) {
    case 'CONFIRMED':
      // 문제를 알아봤다는 뜻이다. 그날 스터디에 셌는지(배정)는 오늘 현황에서 본다
      return <span className="status status-good">확인됨</span>;
    case 'PENDING_IDENTIFICATION':
      return <span className="status status-warn">확인 대기</span>;
    case 'IGNORED':
      return <span className="status status-neutral">인증에 쓰지 않음</span>;
  }
}
