import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { browser } from '../browser';
import { meQueryKey } from '../auth/useMe';
import { repositoriesQueryKey } from './GithubConnectPage';
import {
  activeInstallation,
  me,
  mySolve,
  ORGANIZATION_NOTICE,
  repositoriesResponse,
  repository,
  solvePage,
  studyPage,
} from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const REPOSITORIES = '/api/me/github/repositories';
const SOLVES = '/api/me/solves';
const INSTALL_URL = 'https://github.com/apps/studybot-test/installations/new?state=state-1';
const GUIDE = '풀이 레포를 연결했어요. 이 레포에 테스트 커밋을 올려 자동 인증이 되는지 확인해 보세요.';

const algo = repository(11, 'octo-member/algo');
const boj = repository(12, 'octo-member/boj', { private: true });
const linkedBoj = { repoId: 12, fullName: 'octo-member/boj', defaultBranch: 'main', status: 'ACTIVE' };

function calls(fake: { requests: Request[] }, path: string): number {
  return fake.requests.filter((request) => new URL(request.url).pathname === path).length;
}

/** 레포 목록과 연결을 서버처럼 기억한다. PUT으로 고른 레포가 다음 목록 조회에 연결로 보인다. */
function linkingApi(repositories = [algo, boj], linked: typeof linkedBoj | null = null) {
  let current = linked;
  return {
    'GET /api/me': me,
    'GET /api/me/github/repositories': () =>
      json(
        repositoriesResponse({
          installation: activeInstallation,
          linkedRepository: current,
          repositories: repositories.map((repo) => ({ ...repo, linked: repo.repoId === current?.repoId })),
        }),
      ),
    'PUT /api/me/linked-repository': async (request: Request) => {
      const { repoId } = (await request.clone().json()) as { repoId: number };
      const repo = repositories.find((candidate) => candidate.repoId === repoId);
      if (repo === undefined) {
        return problem(404, '설치한 레포에서 찾지 못했어요. GitHub App 설정에서 이 레포를 더해 주세요.');
      }
      current = { repoId, fullName: repo.fullName, defaultBranch: repo.defaultBranch, status: 'ACTIVE' };
      return json({ ...current, guide: GUIDE });
    },
    'GET /api/me/solves': solvePage([]),
  };
}

/** 내 풀이를 서버처럼 `source`로 거르고 `size`개까지만 준다 (S25). `source`가 없으면 모두, `size`가 없으면 20개다. */
function solvesBySource(solves: ReturnType<typeof mySolve>[]) {
  return (request: Request) => {
    const query = new URL(request.url).searchParams;
    const sources = query.getAll('source');
    const matching = solves.filter((solve) => sources.length === 0 || sources.includes(solve.source));
    return json(solvePage(matching.slice(0, Number(query.get('size') ?? 20))));
  };
}

describe('GitHub 연결 (화면 5)', () => {
  it('S16: 설치 전이면 단계 안내(백준허브 → 풀이 레포 → App 설치)와 조직 레포 안내를 보여 준다 (2.6 화면 5, 5.2)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/github/repositories': repositoriesResponse() });

    renderRoute('/github');

    expect(await screen.findByRole('heading', { name: '백준허브 설치' })).toBeTruthy();
    expect(screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)).toEqual([
      '백준허브 설치',
      '풀이 레포 정하기',
      'GitHub App 설치',
    ]);
    expect(screen.getByText(ORGANIZATION_NOTICE)).toBeTruthy();
    const guide = screen.getByRole('link', { name: /백준허브 안내 보기/ });
    expect(guide.getAttribute('href')).toBe('https://github.com/BaekjoonHub/BaekjoonHub');
    expect(guide.getAttribute('rel')).toContain('noopener');
    expect(screen.getByText(/수동 인증으로도 시작할 수 있어요/)).toBeTruthy();
  });

  it('S16: GitHub App 설치하기를 누르면 그때 설치 주소(1회용 state)를 받아 GitHub로 이동한다', async () => {
    const assign = vi.spyOn(browser, 'assign').mockImplementation(() => undefined);
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': repositoriesResponse(),
      'GET /api/github/install-url': { url: INSTALL_URL, notice: ORGANIZATION_NOTICE },
    });

    renderRoute('/github');
    const install = await screen.findByRole('button', { name: 'GitHub App 설치하기' });
    expect(calls(fake, '/api/github/install-url')).toBe(0);
    fireEvent.click(install);

    await waitFor(() => {
      expect(assign).toHaveBeenCalledWith(INSTALL_URL);
    });
    expect(calls(fake, '/api/github/install-url')).toBe(1);
  });

  it('S16: 설치 주소를 받지 못하면 서버 안내를 보여 주고 이동하지 않는다', async () => {
    const assign = vi.spyOn(browser, 'assign').mockImplementation(() => undefined);
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': repositoriesResponse(),
      'GET /api/github/install-url': () => problem(500, '잠시 뒤 다시 시도해 주세요.'),
    });

    renderRoute('/github');
    fireEvent.click(await screen.findByRole('button', { name: 'GitHub App 설치하기' }));

    expect((await screen.findByRole('alert')).textContent).toBe('잠시 뒤 다시 시도해 주세요.');
    expect(assign).not.toHaveBeenCalled();
  });

  it('S16: 설치하고 홈(/?github_setup=ok)으로 돌아오면 /github로 가서 3초마다 설치를 확인하고, 설치가 보이면 멈춘다 (사람이 정함 2026-12-06)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      let seen = 0;
      const fake = installFakeApi({
        'GET /api/me': me,
        'GET /api/me/github/repositories': () => {
          seen += 1;
          return json(seen < 2 ? repositoriesResponse() : repositoriesResponse({ installation: activeInstallation, repositories: [algo, boj] }));
        },
      });

      const { router } = renderRoute('/?github_setup=ok');

      expect(await screen.findByText(/설치를 확인하는 중이에요/)).toBeTruthy();
      expect(router.state.location.pathname).toBe('/github');
      expect(router.state.location.search).toBe('');
      expect(calls(fake, '/api/studies')).toBe(0);
      // 확인을 시작하면 라우터 상태를 지워, 새로 고침이나 뒤로 가기로 다시 열 때는 자동 확인을 하지 않는다
      await waitFor(() => {
        expect(router.state.location.state).toBeNull();
      });

      await act(() => vi.advanceTimersByTimeAsync(3000));

      expect(await screen.findByRole('button', { name: 'octo-member/algo 연결' })).toBeTruthy();
      expect(screen.queryByText(/설치를 확인하는 중이에요/)).toBeNull();
      const afterInstalled = calls(fake, REPOSITORIES);
      await act(() => vi.advanceTimersByTimeAsync(9000));
      expect(calls(fake, REPOSITORIES)).toBe(afterInstalled);
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 서버가 state를 확인하지 못한 채 돌아와도(/?github_setup=unverified) 같은 화면에서 연결 상태를 확인한다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const fake = installFakeApi({ 'GET /api/me': me, 'GET /api/me/github/repositories': repositoriesResponse() });

      const { router } = renderRoute('/?github_setup=unverified');

      expect(await screen.findByText(/설치를 확인하는 중이에요/)).toBeTruthy();
      expect(router.state.location.pathname).toBe('/github');
      await act(() => vi.advanceTimersByTimeAsync(3000));
      await waitFor(() => {
        expect(calls(fake, REPOSITORIES)).toBeGreaterThanOrEqual(2);
      });
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 1분이 지나도 설치가 보이지 않으면 확인을 멈추고 다시 확인 버튼을 보여 준다 (사람이 정함 2026-12-06 "3초마다 최대 1분 자동")', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const fake = installFakeApi({ 'GET /api/me': me, 'GET /api/me/github/repositories': repositoriesResponse() });

      renderRoute('/?github_setup=ok');
      await screen.findByText(/설치를 확인하는 중이에요/);
      await act(() => vi.advanceTimersByTimeAsync(60_000));

      expect(await screen.findByText(/아직 설치를 확인하지 못했어요/)).toBeTruthy();
      const polled = calls(fake, REPOSITORIES);
      expect(polled).toBeGreaterThanOrEqual(19);
      expect(polled).toBeLessThanOrEqual(22);
      await act(() => vi.advanceTimersByTimeAsync(30_000));
      expect(calls(fake, REPOSITORIES)).toBe(polled);

      fireEvent.click(screen.getByRole('button', { name: '다시 확인' }));
      await waitFor(() => {
        expect(calls(fake, REPOSITORIES)).toBe(polled + 1);
      });
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 화면을 바로 열면 자동으로 다시 조회하지 않는다 (설치하고 돌아왔을 때만)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const fake = installFakeApi({ 'GET /api/me': me, 'GET /api/me/github/repositories': repositoriesResponse() });

      renderRoute('/github');
      await screen.findByRole('heading', { name: '백준허브 설치' });
      await act(() => vi.advanceTimersByTimeAsync(10_000));

      expect(calls(fake, REPOSITORIES)).toBe(1);
      expect(screen.queryByText(/설치를 확인하는 중이에요/)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 설치했고 레포가 여러 개면 하나를 골라 연결하고(CSRF 헤더), 연결 안내와 테스트 커밋 확인을 보여 준다 (5.2)', async () => {
    document.cookie = 'XSRF-TOKEN=tok-link; path=/';
    const fake = installFakeApi(linkingApi());

    renderRoute('/github');

    expect(await screen.findByRole('heading', { name: '풀이 레포 고르기' })).toBeTruthy();
    expect(screen.getByText(ORGANIZATION_NOTICE)).toBeTruthy();
    expect(screen.getByText('비공개')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'octo-member/boj 연결' }));

    expect(await screen.findByText(GUIDE)).toBeTruthy();
    const put = fake.requests.find((request) => request.method === 'PUT');
    expect(new URL(put?.url ?? '').pathname).toBe('/api/me/linked-repository');
    expect(await put?.json()).toEqual({ repoId: 12 });
    expect(put?.headers.get('X-XSRF-TOKEN')).toBe('tok-link');
    expect(screen.getByRole('heading', { name: '테스트 커밋 확인' })).toBeTruthy();
    expect(screen.getByText('octo-member/boj')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'octo-member/algo 연결' })).toBeNull();
  });

  it('S16: 레포를 고르지 못하면(404 등) 서버 안내를 보여 준다', async () => {
    installFakeApi({
      ...linkingApi(),
      'PUT /api/me/linked-repository': () => problem(409, 'GitHub App 설치가 정지돼 있어요. GitHub 설정에서 정지를 풀어 주세요.'),
    });

    renderRoute('/github');
    fireEvent.click(await screen.findByRole('button', { name: 'octo-member/algo 연결' }));

    expect((await screen.findByRole('alert')).textContent).toBe(
      'GitHub App 설치가 정지돼 있어요. GitHub 설정에서 정지를 풀어 주세요.',
    );
  });

  it('S16: 설치는 했지만 고른 레포가 없으면 GitHub에서 레포를 더하라고 안내한다', async () => {
    const assign = vi.spyOn(browser, 'assign').mockImplementation(() => undefined);
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': repositoriesResponse({ installation: activeInstallation }),
      'GET /api/github/install-url': { url: INSTALL_URL, notice: ORGANIZATION_NOTICE },
    });

    renderRoute('/github');

    expect(await screen.findByText(/고른 레포가 없어요/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'GitHub에서 레포 고르기' }));
    await waitFor(() => {
      expect(assign).toHaveBeenCalledWith(INSTALL_URL);
    });
  });

  it('S16: 연결했으면 레포와 기본 브랜치, 최근 GitHub 커밋 기록(확인됨·확인 대기)을 보여 준다 (2.5 테스트 커밋 확인)', async () => {
    const fake = installFakeApi({
      ...linkingApi([boj], linkedBoj),
      'GET /api/me/solves': solvesBySource([
        mySolve(3, {
          platform: null,
          problemNo: null,
          title: null,
          rawPath: 'notes/README.md',
          status: 'PENDING_IDENTIFICATION',
          receivedAt: '2026-12-06T04:00:00Z',
        }),
        mySolve(2, { source: 'SELF_REPORT', problemNo: '1001', title: 'A-B' }),
        mySolve(1),
      ]),
    });

    renderRoute('/github');

    expect(await screen.findByText('octo-member/boj')).toBeTruthy();
    expect(screen.getByText(/기본 브랜치 main/)).toBeTruthy();
    const list = await screen.findByRole('list', { name: '최근 받은 커밋' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]?.textContent).toContain('notes/README.md');
    expect(items[0]?.textContent).toContain('확인 대기');
    expect(items[0]?.textContent).toContain('12월 6일 오후 1:00');
    expect(items[1]?.textContent).toContain('백준 1000 A+B');
    expect(items[1]?.textContent).toContain('확인됨');
    expect(screen.queryByText(/A-B/)).toBeNull();
    const solves = fake.requests.find((request) => new URL(request.url).pathname === SOLVES);
    expect(new URL(solves?.url ?? '').searchParams.get('size')).toBe('5');
  });

  it('S25: 수동 인증이 많이 쌓여도 GitHub 커밋을 보여 준다. 서버에 GITHUB·RECOVERY만 달라고 하고, 누락 복구로 받은 커밋도 보인다', async () => {
    const fake = installFakeApi({
      ...linkingApi([boj], linkedBoj),
      'GET /api/me/solves': solvesBySource([
        ...Array.from({ length: 25 }, (_, index) =>
          mySolve(100 + index, { source: 'SELF_REPORT', problemNo: String(2000 + index), title: '수동 인증' }),
        ),
        mySolve(2, { source: 'RECOVERY', problemNo: '1001', title: 'A-B' }),
        mySolve(1),
      ]),
    });

    renderRoute('/github');

    const list = await screen.findByRole('list', { name: '최근 받은 커밋' });
    expect(within(list).getAllByRole('listitem').map((item) => item.querySelector('.commit-title')?.textContent)).toEqual([
      '백준 1001 A-B',
      '백준 1000 A+B',
    ]);
    const solves = fake.requests.find((request) => new URL(request.url).pathname === SOLVES);
    expect(new URL(solves?.url ?? '').searchParams.getAll('source')).toEqual(['GITHUB', 'RECOVERY']);
  });

  it('S16: 최근 GitHub 커밋 기록은 5개까지만 보여 준다', async () => {
    installFakeApi({
      ...linkingApi([boj], linkedBoj),
      'GET /api/me/solves': solvePage(
        Array.from({ length: 7 }, (_, index) => mySolve(index + 1, { problemNo: String(1000 + index) })),
      ),
    });

    renderRoute('/github');

    const list = await screen.findByRole('list', { name: '최근 받은 커밋' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(5);
  });

  it('S16: 아직 받은 커밋이 없으면 안내하고, 다시 확인을 누르면 내 풀이를 새로 불러온다', async () => {
    let solves = solvePage([]);
    const fake = installFakeApi({ ...linkingApi([boj], linkedBoj), 'GET /api/me/solves': () => json(solves) });

    renderRoute('/github');

    expect(await screen.findByText(/백준허브로 한 문제를 풀어 커밋하면 여기에 떠요/)).toBeTruthy();
    solves = solvePage([mySolve(1)]);
    fireEvent.click(screen.getByRole('button', { name: '다시 확인' }));

    expect(await screen.findByText(/백준 1000 A\+B/)).toBeTruthy();
    expect(calls(fake, SOLVES)).toBe(2);
  });

  it('S16: 연결한 뒤에도 레포 바꾸기로 다른 레포를 고를 수 있다 (사용자당 레포 1개, 5.2)', async () => {
    const fake = installFakeApi(linkingApi([repository(11, 'octo-member/algo'), boj], { ...linkedBoj, repoId: 11, fullName: 'octo-member/algo' }));

    renderRoute('/github');
    fireEvent.click(await screen.findByRole('button', { name: '레포 바꾸기' }));

    expect(screen.queryByRole('button', { name: 'octo-member/algo 연결' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'octo-member/boj 연결' }));

    expect(await screen.findByText(GUIDE)).toBeTruthy();
    const put = fake.requests.find((request) => request.method === 'PUT');
    expect(await put?.json()).toEqual({ repoId: 12 });
    expect(screen.getByText('octo-member/boj')).toBeTruthy();
  });

  it('S16: 레포를 바꾸는 요청 중에는 그대로 두기를 누를 수 없다 (서버에서는 이미 바뀌었을 수 있음, PR #65 리뷰)', async () => {
    const server = linkingApi([algo, boj], { ...linkedBoj, repoId: 11, fullName: 'octo-member/algo' });
    let release: () => void = () => undefined;
    installFakeApi({
      ...server,
      'PUT /api/me/linked-repository': async (request: Request) => {
        await new Promise<void>((resolve) => {
          release = resolve;
        });
        return server['PUT /api/me/linked-repository'](request);
      },
    });

    renderRoute('/github');
    fireEvent.click(await screen.findByRole('button', { name: '레포 바꾸기' }));
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '그대로 두기' }).disabled).toBe(false);
    fireEvent.click(screen.getByRole('button', { name: 'octo-member/boj 연결' }));

    await waitFor(() => {
      expect(screen.getByRole<HTMLButtonElement>('button', { name: '그대로 두기' }).disabled).toBe(true);
    });
    act(() => {
      release();
    });
    expect(await screen.findByText(GUIDE)).toBeTruthy();
  });

  it('S16: 연결하기 전에 시작한 목록 조회가 연결한 뒤에 와도 고른 레포를 연결된 것으로 보여 준다 (PR #65 리뷰)', async () => {
    const server = linkingApi();
    let hold = false;
    let release: () => void = () => undefined;
    const fake = installFakeApi({
      ...server,
      'GET /api/me/github/repositories': async () => {
        // 요청을 받은 때의 목록(아직 연결 없음)을 연결이 끝난 뒤에 돌려준다
        const response = server['GET /api/me/github/repositories']();
        if (hold) {
          hold = false;
          await new Promise<void>((resolve) => {
            release = resolve;
          });
        }
        return response;
      },
    });

    const { queryClient } = renderRoute('/github');
    expect(await screen.findByRole('heading', { name: '풀이 레포 고르기' })).toBeTruthy();
    hold = true;
    act(() => {
      void queryClient.refetchQueries({ queryKey: repositoriesQueryKey });
    });
    await waitFor(() => {
      expect(calls(fake, REPOSITORIES)).toBe(2);
    });
    fireEvent.click(screen.getByRole('button', { name: 'octo-member/boj 연결' }));
    expect(await screen.findByText(GUIDE)).toBeTruthy();

    act(() => {
      release();
    });
    await waitFor(() => {
      expect(queryClient.isFetching({ queryKey: repositoriesQueryKey })).toBe(0);
    });
    expect(screen.getByText(GUIDE)).toBeTruthy();
    expect(screen.getByText('octo-member/boj')).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '풀이 레포 고르기' })).toBeNull();
  });

  it('S16: 설치나 연결이 정지됐으면 정지를 풀라고 안내하고 그동안은 수동 인증으로 안내한다 (5.2)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': repositoriesResponse({
        installation: { ...activeInstallation, status: 'SUSPENDED' },
        linkedRepository: { ...linkedBoj, status: 'SUSPENDED' },
      }),
    });

    renderRoute('/github');

    expect(await screen.findByText(/설치가 정지돼 있어요/)).toBeTruthy();
    expect(screen.getByText(/수동 인증/)).toBeTruthy();
    expect(screen.getByText('octo-member/boj')).toBeTruthy();
    expect(calls(fake, SOLVES)).toBe(0);
  });

  it('S16: 목록을 불러오지 못하면(503) 서버 안내와 다시 시도를 보여 준다', async () => {
    let fail = true;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': () =>
        fail ? problem(503, 'GitHub에 잠시 연결할 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(repositoriesResponse()),
    });

    renderRoute('/github');

    expect((await screen.findByRole('alert')).textContent).toBe('GitHub에 잠시 연결할 수 없어요. 잠시 뒤 다시 시도해 주세요.');
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('heading', { name: '백준허브 설치' })).toBeTruthy();
  });

  it('S16: 레포가 한 페이지(100개)를 넘으면 더 보기로 다음 페이지를 불러온다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': (request) => {
        const page = Number(new URL(request.url).searchParams.get('page'));
        return json(
          repositoriesResponse({
            installation: activeInstallation,
            repositories: page === 0 ? [algo] : [boj],
            page,
            totalPages: 2,
            totalElements: 101,
          }),
        );
      },
    });

    renderRoute('/github');
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

    expect(await screen.findByRole('button', { name: 'octo-member/boj 연결' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'octo-member/algo 연결' })).toBeTruthy();
    const pages = fake.requests
      .filter((request) => new URL(request.url).pathname === REPOSITORIES)
      .map((request) => new URL(request.url).searchParams);
    expect(pages.map((params) => [params.get('page'), params.get('size')])).toEqual([
      ['0', '100'],
      ['1', '100'],
    ]);
  });

  it('S16: 서버가 보여 주는 앞의 1,000개(10페이지)까지 불러오면 더 보기를 멈추고 그 범위를 안내한다 (PR #65 리뷰)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': (request) => {
        const page = Number(new URL(request.url).searchParams.get('page'));
        if (page >= 10) {
          return problem(400, '레포 목록은 앞의 1,000개까지 볼 수 있어요.');
        }
        return json(
          repositoriesResponse({
            installation: activeInstallation,
            repositories: [repository(100 + page, `octo-member/repo-${String(page)}`)],
            page,
            totalPages: 11,
            totalElements: 1001,
          }),
        );
      },
    });

    renderRoute('/github');
    for (let page = 1; page < 10; page += 1) {
      fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));
      expect(await screen.findByRole('button', { name: `octo-member/repo-${String(page)} 연결` })).toBeTruthy();
    }

    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull();
    expect(screen.getByText(/앞의 1,000개까지/)).toBeTruthy();
    const pages = fake.requests
      .filter((request) => new URL(request.url).pathname === REPOSITORIES)
      .map((request) => new URL(request.url).searchParams.get('page'));
    expect(pages).toEqual(['0', '1', '2', '3', '4', '5', '6', '7', '8', '9']);
  });

  it('S16: 로그인하지 않았으면 로그인 버튼과 받는 정보·처리방침을 보여 준다', async () => {
    const fake = installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/github');

    expect((await screen.findByRole('link', { name: 'GitHub로 로그인' })).getAttribute('href')).toBe(
      '/oauth2/authorization/github',
    );
    expect(screen.getByRole('link', { name: '개인정보처리방침' })).toBeTruthy();
    expect(calls(fake, REPOSITORIES)).toBe(0);
  });

  it('S16: 로그인하지 않은 것을 확인한 뒤 다시 조회만 실패하면(503) 로그인 안내를 그대로 보여 준다 (PR #65 리뷰)', async () => {
    let fail = false;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : loggedOut()),
    });

    const { queryClient } = renderRoute('/github');
    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    fail = true;
    act(() => {
      void queryClient.refetchQueries({ queryKey: meQueryKey });
    });
    await waitFor(() => {
      expect(queryClient.getQueryState(meQueryKey)?.status).toBe('error');
    });
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));

    expect(within(main).getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(within(main).queryByRole('alert')).toBeNull();
  });

  it('S16: 로그인 정보를 불러오지 못하면(503) 로그인 안내 대신 서버 안내와 다시 시도를 보여 준다 (PR #65 리뷰)', async () => {
    let fail = true;
    const fake = installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(me)),
      'GET /api/me/github/repositories': repositoriesResponse(),
    });

    renderRoute('/github');

    const main = await screen.findByRole('main');
    expect((await within(main).findByRole('alert')).textContent).toBe('잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.');
    expect(within(main).queryByRole('link', { name: 'GitHub로 로그인' })).toBeNull();
    expect(calls(fake, REPOSITORIES)).toBe(0);
    fail = false;
    fireEvent.click(within(main).getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('heading', { name: '백준허브 설치' })).toBeTruthy();
  });
});

describe('화면 5에서 내 풀이(화면 7)로', () => {
  it('S16: 설치 전 안내의 수동 인증 문장 뒤에 내 풀이(/solves)로 가는 링크가 있다 (progress 2026-12-06 남은 일)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/github/repositories': repositoriesResponse() });

    renderRoute('/github');

    await screen.findByRole('heading', { name: '백준허브 설치' });
    expect(screen.getByRole('link', { name: '내 풀이로 가기' }).getAttribute('href')).toBe('/solves');
  });

  it('S16: 정지 안내에 내 풀이(/solves)로 가는 링크가 있다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/github/repositories': repositoriesResponse({
        installation: { ...activeInstallation, status: 'SUSPENDED' },
        linkedRepository: { ...linkedBoj, status: 'SUSPENDED' },
      }),
    });

    renderRoute('/github');

    await screen.findByText(/설치가 정지돼 있어요/);
    expect(screen.getByRole('link', { name: '내 풀이로 가기' }).getAttribute('href')).toBe('/solves');
  });

  it('S16: 확인 대기 커밋의 안내에 내 풀이(/solves)로 가는 링크가 있다', async () => {
    installFakeApi({
      ...linkingApi([boj], linkedBoj),
      'GET /api/me/solves': solvePage([
        mySolve(3, { platform: null, problemNo: null, title: null, rawPath: 'notes/README.md', status: 'PENDING_IDENTIFICATION' }),
      ]),
    });

    renderRoute('/github');

    const list = await screen.findByRole('list', { name: '최근 받은 커밋' });
    expect(within(list).getByRole('link', { name: '내 풀이로 가기' }).getAttribute('href')).toBe('/solves');
  });
});

describe('머리글', () => {
  it('S16: 로그인했으면 머리글에 GitHub 연결 링크가 있다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });

    renderRoute('/');

    expect((await screen.findByRole('link', { name: 'GitHub 연결' })).getAttribute('href')).toBe('/github');
  });

  it('S16: 로그인했으면 머리글에 내 풀이(/solves) 링크가 있다 (화면 7)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });

    renderRoute('/');

    expect((await screen.findByRole('link', { name: '내 풀이' })).getAttribute('href')).toBe('/solves');
  });
});
