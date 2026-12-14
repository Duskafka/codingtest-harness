import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { invitationPreview, me, studyDetail, studyPage, study } from '../test/fixtures';
import { installFakeApi, json } from '../test/fakeApi';
import { fakeSubscription, installFakePush, VAPID_PUBLIC_KEY } from '../test/fakePush';
import { renderRoute } from '../test/render';
import { THIS_DEVICE_KEY, thisDevice } from './thisDevice';
import { pushDeviceKey } from './usePushDevice';

afterEach(() => {
  thisDevice.clear();
  localStorage.clear();
});

/** 새로 가입하는 초대 흐름 (내 목록에 없던 스터디). */
function joinRoutes(extra: Record<string, Parameters<typeof installFakeApi>[0][string]> = {}) {
  return {
    'GET /api/me': me,
    'GET /api/studies': studyPage([]),
    'GET /api/invitations/tok-push': invitationPreview(),
    'POST /api/invitations/tok-push/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
    'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
    ...extra,
  };
}

async function join() {
  renderRoute('/invite#tok-push');
  fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
  await screen.findByRole('heading', { name: '가입했어요' });
}

/** 알림 받기 칸. 기기 상태(권한·구독)를 읽은 뒤에 나타난다. */
function optIn(): Promise<HTMLElement> {
  return screen.findByRole('region', { name: '마감 전에 알려 드릴까요?' });
}

describe('가입 직후 알림 권한 요청 (S16 만들 것 4)', () => {
  it('S16: 가입 완료 화면에 알림 받기 칸이 있고, 누르면 그 자리에서 권한을 묻고 구독을 등록한다 (5.8 가입한 직후)', async () => {
    const fake = installFakeApi(
      joinRoutes({ 'POST /api/me/push-subscriptions': () => json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201) }),
    );
    const push = installFakePush({ permission: 'default', answer: 'granted' });

    await join();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
    const button = within(await optIn()).getByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);
    expect(push.mocks.requestPermission).toHaveBeenCalledTimes(1);

    expect(await screen.findByText(/이 기기로 알림을 받아요/)).toBeTruthy();
    const post = fake.requests.find((request) => request.method === 'POST' && new URL(request.url).pathname === '/api/me/push-subscriptions');
    expect(JSON.parse(await (post?.clone().text() ?? Promise.resolve('null'))) as unknown).toEqual(fakeSubscription);
    expect(JSON.parse(localStorage.getItem(THIS_DEVICE_KEY) ?? 'null') as unknown).toEqual({ userId: me.id, subscriptionId: 41 });
    expect(within(await optIn()).getByRole('link', { name: '알림 설정' }).getAttribute('href')).toBe('/notifications');
  });

  it('S16: 이미 이 기기로 알림을 받고 있으면 칸을 보여 주지 않는다', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    installFakeApi(joinRoutes());
    installFakePush({ permission: 'granted', subscribed: true });

    await join();

    // 기기 상태를 읽은 뒤에도 칸이 없다
    await waitFor(() => {
      expect(screen.queryByRole('region', { name: '마감 전에 알려 드릴까요?' })).toBeNull();
    });
    expect(screen.queryByRole('button', { name: '알림 받기' })).toBeNull();
  });

  it('S16: iPhone 사파리(홈 화면 앱 아님)에서는 버튼 대신 홈 화면에 추가하라는 안내와 알림 설정 링크를 보여 준다', async () => {
    installFakeApi(joinRoutes());
    const push = installFakePush({ support: { push: false, ios: true, standalone: false } });

    await join();

    const region = await optIn();
    expect(within(region).getByText(/홈 화면에 추가한 studybot에서 알림을 받아요/)).toBeTruthy();
    expect(within(region).getByRole('link', { name: '받는 방법 보기' }).getAttribute('href')).toBe('/notifications');
    expect(within(region).queryByRole('button')).toBeNull();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
  });

  it('S16: 알림이 막힌 브라우저면 알림 설정으로 가는 링크만 보여 준다', async () => {
    installFakeApi(joinRoutes());
    installFakePush({ permission: 'denied' });

    await join();

    const region = await screen.findByRole('region', { name: '마감 전에 알려 드릴까요?' });
    expect(within(region).getByText(/알림이 막혀 있어요/)).toBeTruthy();
    expect(within(region).getByRole('link', { name: '알림 설정' }).getAttribute('href')).toBe('/notifications');
    expect(within(region).queryByRole('button')).toBeNull();
  });

  it('S16: 웹 푸시가 없는 브라우저에서는 칸을 보여 주지 않는다', async () => {
    installFakeApi(joinRoutes());
    installFakePush({ support: { push: false, ios: false, standalone: false } });

    await join();

    expect(screen.queryByRole('region', { name: '마감 전에 알려 드릴까요?' })).toBeNull();
  });

  it('S16: 이미 가입한 스터디를 다시 수락한 화면에는 칸이 없다 (가입한 직후가 아님)', async () => {
    installFakeApi(joinRoutes({ 'GET /api/studies': studyPage([study(21, '알고리즘 아침반')]) }));
    installFakePush({ permission: 'default' });

    renderRoute('/invite#tok-push');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '이미 가입한 스터디예요' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '마감 전에 알려 드릴까요?' })).toBeNull();
  });

  it('S16: 방장이 자기 초대 링크로 수락한 화면에는 칸이 없다 (가입한 직후가 아님)', async () => {
    installFakeApi(
      joinRoutes({ 'POST /api/invitations/tok-push/accept': () => json({ studyId: 21, myRole: 'OWNER', judgedFrom: '2026-12-01' }) }),
    );
    installFakePush({ permission: 'default' });

    renderRoute('/invite#tok-push');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '이미 방장인 스터디예요' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '마감 전에 알려 드릴까요?' })).toBeNull();
  });

  it('S16: 스터디를 만든 직후 화면에도 알림 받기 칸이 있다 (방장 여정 2.5 "알림 허용")', async () => {
    installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(13, '새 스터디'), 201),
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
    });
    const push = installFakePush({ permission: 'default' });

    renderRoute('/studies/new');
    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '새 스터디' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
    await screen.findByRole('heading', { name: '스터디를 만들었어요' });

    expect(within(await optIn()).getByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
  });

  it('S16: 첫 방문(랜딩·내 스터디)에서는 권한을 묻지 않고 칸도 없다 (5.8 "첫 방문이 아니라")', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });
    const push = installFakePush({ permission: 'default' });

    renderRoute('/');

    expect(await screen.findByRole('heading', { name: '내 스터디' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '마감 전에 알려 드릴까요?' })).toBeNull();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
  });

  it('S16: 칸에서 알림을 받기 시작한 뒤 이 기기 구독이 사라지면(다른 탭에서 해제) 다시 알림 받기 버튼을 보여 준다 (CodeRabbit #94)', async () => {
    installFakeApi(
      joinRoutes({ 'POST /api/me/push-subscriptions': () => json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201) }),
    );
    const push = installFakePush({ permission: 'default', answer: 'granted' });

    const { queryClient } = renderRoute('/invite#tok-push');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
    const button = within(await optIn()).getByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);
    expect(await screen.findByText(/이 기기로 알림을 받아요/)).toBeTruthy();

    // 다른 탭에서 이 기기를 해제했다: 브라우저 구독과 기억이 사라지고, 이 탭으로 돌아와 기기 상태를 다시 읽는다
    push.state.subscribed = false;
    localStorage.removeItem(THIS_DEVICE_KEY);
    await act(() => queryClient.invalidateQueries({ queryKey: pushDeviceKey }));

    expect(await within(await optIn()).findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(screen.queryByText(/이 기기로 알림을 받아요/)).toBeNull();
  });

  it('S16: 알림 설정에서 이 기기 구독이 서버에 없다고 확인했으면, 스터디를 만든 직후 칸도 받는 중으로 보지 않고 알림 받기를 보여 준다 (CodeRabbit #94)', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      // 다른 기기에서 41을 해제해 서버 목록에 없다 (목록 전부가 한 페이지에 왔다)
      'GET /api/me/push-subscriptions': { content: [], page: { size: 50, number: 0, totalElements: 0, totalPages: 0 } },
      'POST /api/studies': () => json(studyDetail(13, '새 스터디'), 201),
    });
    installFakePush({ permission: 'granted', subscribed: true });

    const { router } = renderRoute('/notifications');
    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    await act(() => router.navigate('/studies/new'));
    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '새 스터디' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
    await screen.findByRole('heading', { name: '스터디를 만들었어요' });

    expect(within(await optIn()).getByRole('button', { name: '알림 받기' })).toBeTruthy();
  });

  it('S16: 알림 설정을 떠나고 5분이 넘게 지나도(조회 캐시 정리 시간) 서버에 없다고 확인한 것을 잊지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
      installFakeApi({
        'GET /api/me': me,
        'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
        'GET /api/me/push-subscriptions': { content: [], page: { size: 50, number: 0, totalElements: 0, totalPages: 0 } },
        'POST /api/studies': () => json(studyDetail(13, '새 스터디'), 201),
      });
      installFakePush({ permission: 'granted', subscribed: true });

      const { router } = renderRoute('/notifications');
      expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
      await act(() => router.navigate('/studies/new'));
      await act(() => vi.advanceTimersByTimeAsync(6 * 60_000));
      fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '새 스터디' } });
      fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
      await screen.findByRole('heading', { name: '스터디를 만들었어요' });

      expect(within(await optIn()).getByRole('button', { name: '알림 받기' })).toBeTruthy();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 칸에서 등록한 뒤 이 기기 상태를 다시 읽는 중이어도 성공 안내를 보여 주고 알림 받기를 다시 보여 주지 않는다', async () => {
    let registered = false;
    installFakeApi(
      joinRoutes({
        'POST /api/me/push-subscriptions': () => {
          registered = true;
          return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
        },
      }),
    );
    const push = installFakePush({ permission: 'default', answer: 'granted' });
    // 등록한 뒤의 기기 상태 읽기는 끝나지 않는다(서비스 워커가 늦음)
    push.mocks.hasSubscription.mockImplementation(() =>
      registered ? new Promise<boolean>(() => undefined) : Promise.resolve(false),
    );

    await join();
    const button = within(await optIn()).getByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);

    expect(await screen.findByText(/이 기기로 알림을 받아요/)).toBeTruthy();
    expect(within(await optIn()).queryByRole('button', { name: '알림 받기' })).toBeNull();
  });

  it('S16: 로그아웃하는 동안에는 가입 완료 칸의 알림 받기를 누를 수 없다 (사람이 정함 2026-12-14 "서로 막기")', async () => {
    let finishLogout: () => void = () => undefined;
    installFakeApi(
      joinRoutes({
        'POST /logout': () =>
          new Promise<Response>((resolve) => {
            finishLogout = () => {
              resolve(new Response(null, { status: 204 }));
            };
          }),
      }),
    );
    const push = installFakePush({ permission: 'default' });

    await join();
    const button = within(await optIn()).getByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

    await waitFor(() => {
      expect(within(screen.getByRole('region', { name: '마감 전에 알려 드릴까요?' })).getByRole('button', { name: '알림 받기' }).hasAttribute('disabled')).toBe(true);
    });
    fireEvent.click(within(screen.getByRole('region', { name: '마감 전에 알려 드릴까요?' })).getByRole('button', { name: '알림 받기' }));
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
    act(() => {
      finishLogout();
    });
  });
});
