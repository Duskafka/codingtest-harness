import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { onSignOut } from '../auth/signOutChannel';
import { THIS_DEVICE_KEY, thisDevice } from '../push/thisDevice';
import { me, studyDetail, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { installFakePush } from '../test/fakePush';
import { renderRoute } from '../test/render';

const MANUAL_URL = 'https://github.com/settings/installations';

afterEach(() => {
  vi.unstubAllGlobals();
  thisDevice.clear();
  localStorage.clear();
});

/** 계정을 삭제하면 로그아웃된 상태가 되는 가짜 API. */
function deletableRoutes(githubApp: Record<string, unknown> = { result: 'REMOVED', manualRemovalUrl: null }) {
  let deleted = false;
  return {
    'GET /api/me': () => (deleted ? loggedOut() : json(me)),
    'GET /api/studies': studyPage([]),
    'DELETE /api/me': () => {
      deleted = true;
      return json({ githubApp });
    },
  };
}

function deleteRequests(fake: ReturnType<typeof installFakeApi>) {
  return fake.requests.filter((request) => request.method === 'DELETE').map((request) => new URL(request.url).pathname);
}

async function confirmDeletion() {
  fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));
  fireEvent.click(await screen.findByRole('button', { name: '삭제하기' }));
}

describe('내 계정과 계정 삭제 (5.16)', () => {
  it('T30: 로그인하면 머리글에 내 계정(/account) 링크가 있다', async () => {
    installFakeApi(deletableRoutes());

    renderRoute('/');

    expect((await screen.findByRole('link', { name: '내 계정' })).getAttribute('href')).toBe('/account');
  });

  it('T30: 로그인하지 않고 열면 로그인 안내가 보이고 삭제 버튼은 없다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/account');

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '계정 삭제' })).toBeNull();
  });

  it('T30: 한 번 더 묻고, 무엇을 지우고 무엇이 남는지 알린다. 그대로 두면 아무것도 보내지 않는다', async () => {
    const fake = installFakeApi(deletableRoutes());

    renderRoute('/account');
    fireEvent.click(await screen.findByRole('button', { name: '계정 삭제' }));

    expect(screen.getByText(/되돌릴 수 없어요/)).toBeTruthy();
    expect(screen.getByText(/'탈퇴한 사용자'/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '그대로 두기' }));

    expect(screen.getByRole('button', { name: '계정 삭제' })).toBeTruthy();
    expect(deleteRequests(fake)).toEqual([]);
  });

  it('T30: 삭제하면 로그아웃된 홈으로 가서 삭제했다고 알리고, 이 기기의 브라우저 구독도 해제한다', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    const fake = installFakeApi(deletableRoutes());
    const push = installFakePush({ permission: 'granted', subscribed: true });

    const { router } = renderRoute('/account');
    await confirmDeletion();

    expect(await screen.findByText('계정을 삭제했어요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(router.state.location.pathname).toBe('/');
    expect(screen.queryByText(me.githubLogin)).toBeNull();
    expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(1);
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
    // 서버의 구독은 계정과 함께 지워져서 따로 지우라고 보내지 않는다
    expect(deleteRequests(fake)).toEqual(['/api/me']);
  });

  it('T30: GitHub App을 지우지 못했으면 직접 지울 곳을 안내한다', async () => {
    installFakeApi(deletableRoutes({ result: 'MANUAL_REMOVAL_NEEDED', manualRemovalUrl: MANUAL_URL }));

    renderRoute('/account');
    await confirmDeletion();

    expect((await screen.findByRole('link', { name: 'GitHub에서 앱 지우기' })).getAttribute('href')).toBe(MANUAL_URL);
  });

  it('T30: 다른 멤버가 있는 스터디의 방장이면(409 OWNS_STUDY) 그 스터디의 설정으로 안내하고 구독은 그대로 둔다', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    installFakeApi({
      ...deletableRoutes(),
      'GET /api/studies/3': studyDetail(3, '알고리즘 아침반', { memberCount: 4 }),
      'DELETE /api/me': () =>
        new Response(
          JSON.stringify({
            status: 409,
            code: 'OWNS_STUDY',
            detail: '다른 멤버가 있는 스터디의 방장이에요. 다른 멤버에게 방장을 넘긴 뒤 계정을 삭제할 수 있어요.',
            studyIds: [3],
          }),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/account');
    await confirmDeletion();

    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText(/방장을 넘긴 뒤/)).toBeTruthy();
    const link = await screen.findByRole('link', { name: '알고리즘 아침반' });
    expect(link.getAttribute('href')).toBe('/studies/3/settings');
    expect(push.mocks.unsubscribe).not.toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).not.toBeNull();
  });

  it('T30: 삭제하지 못하면 알리고 다시 누를 수 있다', async () => {
    installFakeApi({ ...deletableRoutes(), 'DELETE /api/me': () => problem(503, '잠시 뒤 다시 시도해 주세요.') });

    renderRoute('/account');
    await confirmDeletion();

    expect((await screen.findByRole('alert')).textContent).toContain('잠시 뒤 다시 시도해 주세요.');
    expect(screen.getByRole('button', { name: '계정 삭제' })).toBeTruthy();
  });

  it('T30: 삭제됐지만 응답을 잃으면 내 정보를 다시 물어 삭제했다고 알리고, 앱이 남았는지 확인할 곳을 안내한다', async () => {
    let gone = false;
    installFakeApi({
      'GET /api/me': () => (gone ? loggedOut() : json(me)),
      'DELETE /api/me': () => {
        gone = true;
        throw new TypeError('Failed to fetch');
      },
    });

    renderRoute('/account');
    await confirmDeletion();

    expect(await screen.findByText('계정을 삭제했어요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'GitHub에서 앱 지우기' }).getAttribute('href')).toBe(MANUAL_URL);
  });

  it('T30: 응답을 잃고 내 정보도 받지 못하면 삭제됐는지 모른다고 알린다', async () => {
    let offline = false;
    installFakeApi({
      'GET /api/me': () => {
        if (offline) {
          throw new TypeError('Failed to fetch');
        }
        return json(me);
      },
      'DELETE /api/me': () => {
        offline = true;
        throw new TypeError('Failed to fetch');
      },
    });

    renderRoute('/account');
    await confirmDeletion();

    expect((await screen.findByRole('alert')).textContent).toContain('삭제됐는지 확인하지 못했어요');
  });

  it('T30: 삭제하는 동안 로그아웃을 막고, 로그아웃하는 동안 삭제를 막는다', async () => {
    let finish: (response: Response) => void = () => undefined;
    const pending = () =>
      new Promise<Response>((resolve) => {
        finish = resolve;
      });
    installFakeApi({ 'GET /api/me': me, 'DELETE /api/me': pending, 'POST /logout': pending });
    const disabled = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name }).disabled;

    renderRoute('/account');
    await confirmDeletion();
    await waitFor(() => {
      expect(disabled('로그아웃')).toBe(true);
    });
    await act(async () => {
      finish(problem(409, '아직 삭제할 수 없어요.'));
      await Promise.resolve();
    });
    await waitFor(() => {
      expect(disabled('로그아웃')).toBe(false);
    });

    fireEvent.click(screen.getByRole('button', { name: '계정 삭제' }));
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
    await waitFor(() => {
      expect(disabled('삭제하기')).toBe(true);
    });
  });

  it('T30: 삭제하면 같은 브라우저의 다른 탭에도 로그아웃을 알린다', async () => {
    installFakeApi(deletableRoutes());
    const heard = vi.fn();
    const stop = onSignOut(heard);

    renderRoute('/account');
    await confirmDeletion();

    await waitFor(() => {
      expect(heard).toHaveBeenCalled();
    });
    stop();
  });

  it('T30: 이미 삭제된 계정이라 401이면 로그인하지 않은 상태로 바뀐다', async () => {
    let gone = false;
    installFakeApi({
      'GET /api/me': () => (gone ? loggedOut() : json(me)),
      'DELETE /api/me': () => {
        gone = true;
        return loggedOut();
      },
    });

    renderRoute('/account');
    await confirmDeletion();

    await waitFor(() => {
      expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    });
  });
});
