import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Schemas } from '../api/client';
import { dayMember, defaultRule, me, studyDayStatus, studyDetail } from '../test/fixtures';
import { studyDayQueryKey, studyDetailQueryKey } from '../studies/queries';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const SETTINGS = '/studies/1/settings';
const WEBHOOK_URL = 'https://discord.com/api/webhooks/123456/secret-token';

type Detail = Schemas['StudyDetailResponse'];
type Channel = Schemas['ChannelResponse'];

const ownerStudy = studyDetail(1, '알고리즘 아침반', { memberCount: 3 });
/** 1기가 시작한 스터디. 기본 fixture는 1기 시작 전(SCHEDULED)이다. */
const activeStudy = studyDetail(1, '알고리즘 아침반', {
  memberCount: 3,
  season: { seq: 1, startDay: '2026-12-07', endDay: '2027-01-03', status: 'ACTIVE' },
});
const notRegistered: Channel = { registered: false, enabled: false, lastError: null };
const registered: Channel = { registered: true, enabled: true, lastError: null };
const today = studyDayStatus({
  members: [
    dayMember(me.id, me.githubLogin, { role: 'OWNER' }),
    dayMember(8, 'octo-friend'),
    dayMember(9, 'octo-two'),
  ],
});

/** 1기(12월 7일 시작) 전의 오늘 현황. */
const preSeasonToday = studyDayStatus({ studyDay: '2026-12-05', inSeason: false, members: today.members });

function ruleVersion(id: number, effectiveFrom: string, overrides: Partial<Schemas['RuleResponse']> = {}) {
  return { ...defaultRule, id, effectiveFrom, reminderOffsetMinutes: 120, ...overrides } satisfies Schemas['RuleResponse'];
}

function settingsApi(detail: Detail | (() => Response) = ownerStudy, extra: Record<string, unknown> = {}) {
  return {
    'GET /api/me': me,
    'GET /api/studies/1': detail,
    'GET /api/studies/1/today': today,
    'GET /api/studies/1/channels/discord': notRegistered,
    ...extra,
  };
}

/** 테스트가 정한 때에 끝나는 응답 (저장 중 화면을 보려고). */
function deferred() {
  let resolve: (response: Response) => void = () => undefined;
  const promise = new Promise<Response>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

/** 감싼 fieldset이 disabled여도 참이다 (`element.disabled`는 자기 속성만 본다). */
function isDisabled(element: Element) {
  return element.matches(':disabled');
}

function requestsOf(requests: Request[], method: string, path: string) {
  return requests.filter((request) => request.method === method && new URL(request.url).pathname === path);
}

async function bodyOf(requests: Request[], method: string, path: string): Promise<unknown> {
  const request = requestsOf(requests, method, path).at(-1);
  if (request === undefined) {
    throw new Error(`요청이 없어요: ${method} ${path}`);
  }
  return request.json();
}

function section(name: string): HTMLElement {
  return screen.getByRole('region', { name });
}

afterEach(() => {
  Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
});

describe('스터디 설정 (화면 9)', () => {
  it('S16: 받아 둔 상세를 다시 받다가 실패하면 마지막으로 받은 내용이라고 알린다', async () => {
    let fail = false;
    installFakeApi(settingsApi(() => (fail ? json({}, 500) : json(ownerStudy))));
    const { queryClient } = renderRoute(SETTINGS);
    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();

    fail = true;
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(1) });

    expect(
      await screen.findByText('스터디 정보를 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.'),
    ).toBeTruthy();
    expect(screen.getAllByRole('button', { name: '다시 불러오기' }).length).toBeGreaterThan(0);
  });

  it('S16: 받아 둔 상세가 있어도 다시 받을 때 404면(탈퇴 등) 찾지 못했다고 알린다', async () => {
    let gone = false;
    installFakeApi(settingsApi(() => (gone ? problem(404, '스터디를 찾을 수 없어요.') : json(ownerStudy))));
    const { queryClient } = renderRoute(SETTINGS);
    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();

    gone = true;
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(1) });

    expect(await screen.findByText('스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '규칙 저장' })).toBeNull();
  });

  it('S16: 방장이 아니면 방장만 바꿀 수 있다고 알리고 상세 링크를 준다. 디스코드 상태는 조회하지 않는다', async () => {
    const fake = installFakeApi(settingsApi(studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8 })));

    renderRoute(SETTINGS);

    expect(await screen.findByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '스터디 상세' }).getAttribute('href')).toBe('/studies/1');
    expect(screen.queryByRole('button', { name: '규칙 저장' })).toBeNull();
    expect(requestsOf(fake.requests, 'GET', '/api/studies/1/channels/discord')).toHaveLength(0);
  });

  it('S16: 멤버가 아니거나 없는 스터디면 찾지 못했다고 알린다 (404)', async () => {
    installFakeApi(settingsApi(() => problem(404, '스터디를 찾을 수 없어요.')));

    renderRoute(SETTINGS);

    expect(await screen.findByText('스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.')).toBeTruthy();
  });

  it('S16: 방장은 스터디 이름과 설정 칸들을 보고, 상세와 오늘 현황으로 갈 수 있다', async () => {
    installFakeApi(settingsApi());

    renderRoute(SETTINGS);

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();
    expect(screen.getByText('스터디 설정')).toBeTruthy();
    for (const name of ['이름', '규칙', '초대 링크', '디스코드 채널', '멤버와 방장 넘기기']) {
      expect(section(name)).toBeTruthy();
    }
    expect(screen.getByRole('link', { name: '스터디 상세' }).getAttribute('href')).toBe('/studies/1');
    expect(screen.getByRole('link', { name: '오늘 현황' }).getAttribute('href')).toBe('/studies/1/today');
  });

  describe('이름', () => {
    it('S16: 스터디 이름을 바꾼다 (PATCH /api/studies/{id}의 name)', async () => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, { 'PATCH /api/studies/1': { ...ownerStudy, name: '알고리즘 저녁반' } }),
      );
      renderRoute(SETTINGS);

      const input = await screen.findByLabelText('스터디 이름');
      fireEvent.change(input, { target: { value: '  알고리즘 저녁반 ' } });
      fireEvent.click(screen.getByRole('button', { name: '이름 바꾸기' }));

      expect(await screen.findByText('이름을 바꿨어요.')).toBeTruthy();
      expect(await bodyOf(fake.requests, 'PATCH', '/api/studies/1')).toEqual({ name: '알고리즘 저녁반' });
      expect(screen.getByRole('heading', { name: '알고리즘 저녁반', level: 1 })).toBeTruthy();
    });

    it('S16: 이름을 저장하는 동안에는 입력을 잠가 저장 응답이 새 입력을 덮지 않게 한다', async () => {
      const pending = deferred();
      installFakeApi(settingsApi(ownerStudy, { 'PATCH /api/studies/1': () => pending.promise }));
      renderRoute(SETTINGS);

      const input = await screen.findByLabelText<HTMLInputElement>('스터디 이름');
      fireEvent.change(input, { target: { value: '알고리즘 저녁반' } });
      fireEvent.click(screen.getByRole('button', { name: '이름 바꾸기' }));

      await waitFor(() => {
        expect(isDisabled(input)).toBe(true);
      });
      pending.resolve(json({ ...ownerStudy, name: '알고리즘 저녁반' }));
      expect(await screen.findByText('이름을 바꿨어요.')).toBeTruthy();
      expect(isDisabled(input)).toBe(false);
    });

    it('S16: 이름 저장 응답이 방장을 넘긴 뒤에 늦게 와도 방장이 아닌 화면으로 남는다 (상세를 다시 받는다)', async () => {
      const pending = deferred();
      let delegated = false;
      const memberView = { ...ownerStudy, name: '알고리즘 저녁반', myRole: 'MEMBER' as const, ownerUserId: 8 };
      const fake = installFakeApi(
        settingsApi(() => json(delegated ? memberView : ownerStudy), {
          'PATCH /api/studies/1': async (request: Request) => {
            const body = (await request.json()) as { name?: string };
            if (body.name !== undefined) {
              return pending.promise;
            }
            delegated = true;
            return json({ ...ownerStudy, myRole: 'MEMBER', ownerUserId: 8 });
          },
        }),
      );
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '알고리즘 저녁반' } });
      fireEvent.click(screen.getByRole('button', { name: '이름 바꾸기' }));
      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));
      expect(await screen.findByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();

      // 위임 전에 처리된 이름 변경의 응답은 아직 방장(OWNER)이다
      const detailCalls = requestsOf(fake.requests, 'GET', '/api/studies/1').length;
      pending.resolve(json({ ...ownerStudy, name: '알고리즘 저녁반' }));
      await waitFor(() => {
        expect(requestsOf(fake.requests, 'GET', '/api/studies/1').length).toBeGreaterThan(detailCalls);
      });
      await waitFor(() => {
        expect(screen.getByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();
      });
      expect(screen.queryByRole('button', { name: '규칙 저장' })).toBeNull();
    });

    it('S16: 이름이 비어 있으면 보내지 않고 적어 달라고 한다', async () => {
      const fake = installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '   ' } });
      fireEvent.click(screen.getByRole('button', { name: '이름 바꾸기' }));

      expect(screen.getByText('스터디 이름을 적어 주세요.')).toBeTruthy();
      expect(requestsOf(fake.requests, 'PATCH', '/api/studies/1')).toHaveLength(0);
    });

    it('S05 후속: 이름에 글자 방향을 바꾸는 문자가 있으면 보내지 않고 까닭을 알린다', async () => {
      const fake = installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '코테\u202E팀' } });
      fireEvent.click(screen.getByRole('button', { name: '이름 바꾸기' }));

      expect(screen.getByRole('alert').textContent).toContain('이름에 쓸 수 없는 보이지 않는 문자');
      expect(requestsOf(fake.requests, 'PATCH', '/api/studies/1')).toHaveLength(0);
    });
  });

  describe('규칙 (api.md 4.4 규칙 변경, R2)', () => {
    it('S16: 폼은 마지막 예정 버전으로 채우고 그 id를 basedOnRuleId로, 규칙 전체를 보낸다 (S16 만들 것 2-5)', async () => {
      const detail = { ...ownerStudy, upcomingRules: [ruleVersion(502, '2026-12-13', { dailyGoal: 2 })] };
      const fake = installFakeApi(settingsApi(detail, { 'PUT /api/studies/1/rules': detail }));
      renderRoute(SETTINGS);

      const goal = await screen.findByLabelText<HTMLInputElement>('하루 목표 문제 수');
      expect(goal.value).toBe('2');
      fireEvent.change(screen.getByLabelText('유예(분)'), { target: { value: '60' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      await waitFor(() => {
        expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/rules')).toHaveLength(1);
      });
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/rules')).toEqual({
        basedOnRuleId: 502,
        dailyGoal: 2,
        dayBoundary: '00:00',
        graceMinutes: 60,
        restDays: [],
        penaltyType: 'NONE',
        fineAmount: 1000,
        exemptionsPerSeason: 4,
        reminderOffsetMinutes: 120,
        selfReportMode: 'IMMEDIATE',
        seasonLengthDays: 28,
        showFineAmount: false,
      });
    });

    it("S11 후속: '바로 인정' 스터디는 '승인 필요'로 바꿀 수 없다 (결정 제안서 025)", async () => {
      installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      expect(await screen.findByLabelText('하루 목표 문제 수')).toBeTruthy();
      expect(screen.queryByLabelText('수동 인증 방식')).toBeNull();
      expect(screen.queryByRole('option', { name: '승인 필요' })).toBeNull();
    });

    it("S11 후속: 이미 '승인 필요'인 스터디는 지금 값을 보고 '바로 인정'으로 바꿀 수 있다 (결정 제안서 025)", async () => {
      const detail = { ...ownerStudy, rule: ruleVersion(501, '2026-12-07', { selfReportMode: 'APPROVAL_REQUIRED' }) };
      const fake = installFakeApi(settingsApi(detail, { 'PUT /api/studies/1/rules': ownerStudy }));
      renderRoute(SETTINGS);

      const mode = await screen.findByLabelText<HTMLSelectElement>('수동 인증 방식');
      expect(mode.value).toBe('APPROVAL_REQUIRED');
      fireEvent.change(mode, { target: { value: 'IMMEDIATE' } });
      // 저장 전에는 칸이 남아 있어 되돌릴 수 있다
      expect(screen.getByLabelText<HTMLSelectElement>('수동 인증 방식').value).toBe('IMMEDIATE');
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      await waitFor(() => {
        expect(screen.queryByLabelText('수동 인증 방식')).toBeNull();
      });
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/rules')).toMatchObject({
        basedOnRuleId: 501,
        selfReportMode: 'IMMEDIATE',
      });
    });

    it('S16: 예정된 변경이 없으면 지금 규칙으로 채우고 그 id를 보낸다', async () => {
      const fake = installFakeApi(settingsApi(ownerStudy, { 'PUT /api/studies/1/rules': ownerStudy }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '3' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      await waitFor(() => {
        expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/rules')).toHaveLength(1);
      });
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/rules')).toMatchObject({ basedOnRuleId: 501, dailyGoal: 3 });
    });

    it('S16: 기수 중에는 바꾼 항목이 다음 스터디 일부터인지 다음 기수부터인지 저장 전에 보여 주고, 바꾼 것이 없으면 저장하지 않는다 (R2)', async () => {
      installFakeApi(settingsApi(activeStudy));
      renderRoute(SETTINGS);

      const save = await screen.findByRole<HTMLButtonElement>('button', { name: '규칙 저장' });
      expect(save.disabled).toBe(true);
      expect(screen.getByText('바꾼 항목이 없어요.')).toBeTruthy();

      fireEvent.change(screen.getByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.change(screen.getByLabelText('하루 기준 시각'), { target: { value: '02:00' } });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(within(groups).getByText('다음 스터디 일부터')).toBeTruthy();
      expect(within(groups).getByText('하루 목표 1문제 → 2문제')).toBeTruthy();
      expect(within(groups).getByText('다음 기수부터')).toBeTruthy();
      expect(within(groups).getByText('하루 기준 시각 00:00 → 02:00')).toBeTruthy();
      expect(within(groups).getByText(/새 기준 시각이 적용되는 첫날은 26시간이에요/)).toBeTruthy();
      expect(save.disabled).toBe(false);
    });

    it('S16: 1기가 시작하기 전에는 바꾼 항목을 모두 1기 시작일부터로 보여 주고 첫날 길이는 말하지 않는다 (R2)', async () => {
      installFakeApi(settingsApi(ownerStudy, { 'GET /api/studies/1/today': preSeasonToday }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.change(screen.getByLabelText('하루 기준 시각'), { target: { value: '02:00' } });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(await within(groups).findByText('1기 시작일(12월 7일)부터')).toBeTruthy();
      expect(within(groups).getByText('하루 목표 1문제 → 2문제')).toBeTruthy();
      expect(within(groups).getByText('하루 기준 시각 00:00 → 02:00')).toBeTruthy();
      expect(within(groups).queryByText('다음 스터디 일부터')).toBeNull();
      expect(within(groups).queryByText('다음 기수부터')).toBeNull();
      // 1기 시작일부터 첫 버전이 되어 첫날도 새 기준 시각에 시작한다 (24시간)
      expect(within(groups).queryByText(/첫날은/)).toBeNull();
    });

    it('S16: 1기가 시작하기 전에 저장하면 1기 시작일부터 바뀐다고 알린다', async () => {
      const saved = { ...ownerStudy, rule: { ...ownerStudy.rule, id: 505, dailyGoal: 2 } };
      installFakeApi(settingsApi(ownerStudy, { 'GET /api/studies/1/today': preSeasonToday, 'PUT /api/studies/1/rules': saved }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('규칙을 저장했어요. 1기 시작일(12월 7일)부터 바뀌어요.')).toBeTruthy();
      expect(within(section('규칙')).getByText('바꾼 항목이 없어요.')).toBeTruthy();
    });

    it('S16: 1기 시작일이 지났는데 기수 상태가 아직 SCHEDULED면(판정 배치 전) 날짜를 따라 기수 중으로 본다 (5.13 주의, R2)', async () => {
      // 기본 상세는 1기 12월 7일 시작·SCHEDULED, 오늘 현황은 12월 12일
      installFakeApi(settingsApi(ownerStudy));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.change(screen.getByLabelText('하루 기준 시각'), { target: { value: '02:00' } });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(await within(groups).findByText('다음 기수부터')).toBeTruthy();
      expect(within(groups).getByText('다음 스터디 일부터')).toBeTruthy();
      expect(within(groups).queryByText(/1기 시작일/)).toBeNull();
      expect(within(groups).getByText('새 기준 시각이 적용되는 첫날은 26시간이에요.')).toBeTruthy();
    });

    it('S16: 1기 시작 전인지 알려고 받는 오늘 현황을 불러오지 못하면 적용 시점을 짐작하지 않는다', async () => {
      const fake = installFakeApi(settingsApi(ownerStudy, { 'GET /api/studies/1/today': () => problem(500, '잠시 뒤 다시 시도해 주세요.') }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.change(screen.getByLabelText('하루 기준 시각'), { target: { value: '02:00' } });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(await within(groups).findByText('바꾸는 항목')).toBeTruthy();
      expect(within(groups).getByText('하루 목표 1문제 → 2문제')).toBeTruthy();
      expect(within(groups).queryByText(/1기 시작일/)).toBeNull();
      expect(within(groups).queryByText('다음 기수부터')).toBeNull();
      expect(within(groups).queryByText(/첫날은/)).toBeNull();

      // 규칙 칸에서 알리고 다시 불러올 수 있다 (혼자 쓰기는 멤버 칸이 없다)
      const rules = section('규칙');
      expect(await within(rules).findByText(/적용 시점을 확인하지 못했어요/)).toBeTruthy();
      const before = requestsOf(fake.requests, 'GET', '/api/studies/1/today').length;
      fireEvent.click(within(rules).getByRole('button', { name: '다시 불러오기' }));
      await waitFor(() => {
        expect(requestsOf(fake.requests, 'GET', '/api/studies/1/today').length).toBeGreaterThan(before);
      });
    });

    it('S16: 저장 직전에 오늘 현황을 다시 받아 적용 시점이 바뀌었으면(1기 첫날이 됨) 보내지 않고 다시 확인하게 한다 (R2)', async () => {
      let todayCalls = 0;
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return json(todayCalls === 1 ? preSeasonToday : today);
          },
        }),
      );
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      expect(await screen.findByText('1기 시작일(12월 7일)부터')).toBeTruthy();
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(
        await screen.findByText('적용 시점을 다시 확인했더니 달라졌어요. 바꾸려는 규칙의 적용 시점을 확인한 뒤 다시 저장해 주세요.'),
      ).toBeTruthy();
      expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/rules')).toHaveLength(0);
      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(await within(groups).findByText('다음 스터디 일부터')).toBeTruthy();
      expect(within(groups).queryByText(/1기 시작일/)).toBeNull();
      expect(within(groups).getByText('하루 목표 1문제 → 2문제')).toBeTruthy();
    });

    it('S16: 저장 뒤 안내는 서버 응답으로 가른다. 지금 규칙이 그대로면 1기 시작 전이 아니었다 (R2)', async () => {
      // 화면과 저장 직전 확인은 1기 전이었지만, 서버가 받았을 때는 1기 첫날이라 다음 스터디 일부터로 저장했다
      const saved = { ...ownerStudy, upcomingRules: [ruleVersion(506, '2026-12-08', { dailyGoal: 2 })] };
      installFakeApi(settingsApi(ownerStudy, { 'GET /api/studies/1/today': preSeasonToday, 'PUT /api/studies/1/rules': saved }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      expect(await screen.findByText('1기 시작일(12월 7일)부터')).toBeTruthy();
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('규칙을 저장했어요. 예정된 규칙 변경에 적힌 날부터 바뀌어요.')).toBeTruthy();
      expect(within(section('규칙')).getByText('12월 8일부터')).toBeTruthy();
    });

    it('S16: 1기 전 오늘 현황을 받아 둔 뒤 다시 받기가 실패하면 받아 둔 날짜로 적용 시점을 정하지 않는다', async () => {
      let todayCalls = 0;
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return todayCalls === 1 ? json(preSeasonToday) : problem(500, '잠시 뒤 다시 시도해 주세요.');
          },
        }),
      );
      const { queryClient } = renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      expect(await screen.findByText('1기 시작일(12월 7일)부터')).toBeTruthy();
      await queryClient.invalidateQueries({ queryKey: studyDayQueryKey(1, 'today') });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(await within(groups).findByText('바꾸는 항목')).toBeTruthy();
      expect(within(groups).queryByText(/1기 시작일/)).toBeNull();
      expect(within(section('규칙')).getByText(/적용 시점을 확인하지 못했어요/)).toBeTruthy();
    });

    it('S16: 적용 시점을 모른 채 저장하면 보내기 직전 확인이 성공해도 막지 않고 보낸다 (저장 뒤 안내는 응답으로)', async () => {
      let todayCalls = 0;
      const saved = { ...ownerStudy, rule: ruleVersion(509, '2026-12-07', { dailyGoal: 2 }) };
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return todayCalls === 1 ? problem(500, '잠시 뒤 다시 시도해 주세요.') : json(preSeasonToday);
          },
          'PUT /api/studies/1/rules': saved,
        }),
      );
      renderRoute(SETTINGS);

      const rules = await screen.findByRole('region', { name: '규칙' });
      expect(await within(rules).findByText(/적용 시점을 확인하지 못했어요/)).toBeTruthy();
      fireEvent.change(screen.getByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('규칙을 저장했어요. 1기 시작일(12월 7일)부터 바뀌어요.')).toBeTruthy();
      expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/rules')).toHaveLength(1);
      expect(screen.queryByText(/다시 확인했더니 달라졌어요/)).toBeNull();
    });

    it('S16: 규칙을 저장하는 동안에는 입력을 잠가 저장 응답이 새 입력을 덮지 않게 한다', async () => {
      const pending = deferred();
      installFakeApi(settingsApi(activeStudy, { 'PUT /api/studies/1/rules': () => pending.promise }));
      renderRoute(SETTINGS);

      const goal = await screen.findByLabelText<HTMLInputElement>('하루 목표 문제 수');
      fireEvent.change(goal, { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      await waitFor(() => {
        expect(isDisabled(goal)).toBe(true);
      });
      pending.resolve(json({ ...activeStudy, upcomingRules: [ruleVersion(507, '2026-12-13', { dailyGoal: 2 })] }));
      expect(await screen.findByText('규칙을 저장했어요. 예정된 규칙 변경에 적힌 날부터 바뀌어요.')).toBeTruthy();
      expect(isDisabled(goal)).toBe(false);
    });

    it('S16: 벌금 방식이 없음이면 숨겨진 금액은 바꾸지 않는다 (보내는 값도 기준 버전의 금액)', async () => {
      const fake = installFakeApi(
        settingsApi(activeStudy, { 'PUT /api/studies/1/rules': { ...activeStudy, upcomingRules: [ruleVersion(508, '2026-12-13', { dailyGoal: 2 })] } }),
      );
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('벌금 방식'), { target: { value: 'FINE' } });
      fireEvent.change(screen.getByLabelText('실패 한 번의 금액(원)'), { target: { value: '3000' } });
      fireEvent.change(screen.getByLabelText('벌금 방식'), { target: { value: 'NONE' } });

      expect(within(screen.getByRole('region', { name: '바꾸려는 규칙' })).getByText('바꾼 항목이 없어요.')).toBeTruthy();
      expect(screen.getByRole<HTMLButtonElement>('button', { name: '규칙 저장' }).disabled).toBe(true);

      fireEvent.change(screen.getByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));
      expect(await screen.findByText(/규칙을 저장했어요/)).toBeTruthy();
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/rules')).toMatchObject({
        penaltyType: 'NONE',
        fineAmount: activeStudy.rule.fineAmount,
        dailyGoal: 2,
      });
    });

    it('S16: 지금 규칙으로 되돌려 저장해 예정된 변경이 없어지면 지금 규칙이 이어진다고 알린다', async () => {
      const scheduled = { ...activeStudy, upcomingRules: [ruleVersion(602, '2026-12-13', { dailyGoal: 2 })] };
      installFakeApi(settingsApi(scheduled, { 'PUT /api/studies/1/rules': activeStudy }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '1' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('규칙을 저장했어요. 예정된 규칙 변경이 없어져 지금 규칙이 그대로 이어져요.')).toBeTruthy();
      expect(within(section('규칙')).getByText('예정된 규칙 변경이 없어요.')).toBeTruthy();
    });

    it('S16: 예정된 변경이 이미 기준 시각을 바꿨으면 첫날 길이는 지금 기준 시각과 비교한다 (R2)', async () => {
      const scheduled = { ...activeStudy, upcomingRules: [ruleVersion(601, '2027-01-04', { dayBoundary: '02:00' })] };
      installFakeApi(settingsApi(scheduled));
      renderRoute(SETTINGS);

      const boundary = await screen.findByLabelText<HTMLInputElement>('하루 기준 시각');
      expect(boundary.value).toBe('02:00');
      fireEvent.change(boundary, { target: { value: '03:00' } });

      const groups = screen.getByRole('region', { name: '바꾸려는 규칙' });
      expect(within(groups).getByText('하루 기준 시각 02:00 → 03:00')).toBeTruthy();
      // 지난 기수 마지막 날은 지금 기준 시각(00:00)으로 끝난다: 24 + 3 - 0
      expect(within(groups).getByText('새 기준 시각이 적용되는 첫날은 27시간이에요.')).toBeTruthy();

      // 지금 기준 시각으로 되돌리면 예정된 변경을 취소하는 것이라 첫날 길이가 바뀌지 않는다
      fireEvent.change(boundary, { target: { value: '00:00' } });
      expect(within(groups).getByText('하루 기준 시각 02:00 → 00:00')).toBeTruthy();
      expect(within(groups).queryByText(/첫날은/)).toBeNull();
    });

    it('S16: 저장하면 예정된 변경과 적용 시작일을 보여 준다', async () => {
      const saved = { ...activeStudy, upcomingRules: [ruleVersion(503, '2026-12-13', { dailyGoal: 2 })] };
      installFakeApi(settingsApi(activeStudy, { 'PUT /api/studies/1/rules': saved }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('규칙을 저장했어요. 예정된 규칙 변경에 적힌 날부터 바뀌어요.')).toBeTruthy();
      const rules = section('규칙');
      expect(within(rules).getByText('12월 13일부터')).toBeTruthy();
      expect(within(rules).getAllByText('하루 목표 1문제 → 2문제').length).toBeGreaterThan(0);
      expect(within(rules).getByText('바꾼 항목이 없어요.')).toBeTruthy();
    });

    it('S16: 409면 상세를 다시 불러와 새 마지막 버전으로 폼을 다시 채우고, 확인한 뒤 다시 저장하라고 안내한다', async () => {
      const changedElsewhere = { ...ownerStudy, upcomingRules: [ruleVersion(504, '2026-12-13', { dailyGoal: 3 })] };
      let detailCalls = 0;
      const fake = installFakeApi(
        settingsApi(
          () => {
            detailCalls += 1;
            return json(detailCalls === 1 ? ownerStudy : changedElsewhere);
          },
          { 'PUT /api/studies/1/rules': () => problem(409, '규칙이 그사이 바뀌었거나 예정된 변경을 반영하지 않은 값이에요.') },
        ),
      );
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('유예(분)'), { target: { value: '60' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText(/다른 곳에서 규칙이 바뀌어 최신 규칙으로 다시 채웠어요/)).toBeTruthy();
      expect(screen.getByLabelText<HTMLInputElement>('하루 목표 문제 수').value).toBe('3');
      expect(screen.getByLabelText<HTMLInputElement>('유예(분)').value).toBe('30');
      expect(requestsOf(fake.requests, 'GET', '/api/studies/1').length).toBeGreaterThanOrEqual(2);
    });

    it('S16: 409인데 마지막 버전이 그대로면(1기 첫날이 이미 시작) 입력을 그대로 두고 서버 안내를 보여 준다 (R2)', async () => {
      const firstDayStarted = '이 기준 시각으로 바꾸면 1기 첫날이 이미 시작돼요. 1기가 시작한 뒤에 바꾸면 다음 기수부터 적용돼요.';
      installFakeApi(settingsApi(ownerStudy, { 'PUT /api/studies/1/rules': () => problem(409, firstDayStarted) }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 기준 시각'), { target: { value: '05:00' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText(firstDayStarted)).toBeTruthy();
      expect(screen.getByLabelText<HTMLInputElement>('하루 기준 시각').value).toBe('05:00');
      expect(screen.queryByText(/최신 규칙으로 다시 채웠어요/)).toBeNull();
    });

    it('S16: 범위 밖이면(400) 서버 안내를 보여 주고 입력을 그대로 둔다', async () => {
      installFakeApi(settingsApi(ownerStudy, { 'PUT /api/studies/1/rules': () => problem(400, 'dailyGoal: 5 이하여야 합니다') }));
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '9' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText('dailyGoal: 5 이하여야 합니다')).toBeTruthy();
      expect(screen.getByLabelText<HTMLInputElement>('하루 목표 문제 수').value).toBe('9');
    });

    it('S16: 저장하려는데 방장이 아니게 됐으면(403) 상세를 다시 불러와 방장이 아닌 화면을 보여 준다', async () => {
      let detailCalls = 0;
      installFakeApi(
        settingsApi(
          () => {
            detailCalls += 1;
            return json(detailCalls === 1 ? ownerStudy : { ...ownerStudy, myRole: 'MEMBER', ownerUserId: 8 });
          },
          { 'PUT /api/studies/1/rules': () => problem(403, '방장만 할 수 있어요.') },
        ),
      );
      renderRoute(SETTINGS);

      fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
      fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));

      expect(await screen.findByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();
    });
  });

  it('S16: 그룹 스터디는 설정에서 초대 링크를 만든다 (사람이 정함 2026-12-06 "만든 직후 화면 + 설정")', async () => {
    const fake = installFakeApi(
      settingsApi(ownerStudy, {
        'POST /api/studies/1/invitations': () =>
          json({ id: 31, token: 'tok-settings', expiresAt: '2026-12-13T03:00:00Z', maxUses: 30 }, 201),
      }),
    );
    renderRoute(SETTINGS);

    fireEvent.click(await screen.findByRole('button', { name: '초대 링크 만들기' }));

    const url = await screen.findByRole<HTMLInputElement>('textbox', { name: '초대 링크' });
    expect(url.value).toBe(`${window.location.origin}/invite#tok-settings`);
    expect(requestsOf(fake.requests, 'POST', '/api/studies/1/invitations')).toHaveLength(1);
  });

  it('S16: 초대 링크를 복사하지 못하면 링크 칸을 선택하고 직접 복사하라고 알린다. 복사했어요는 성공했을 때만', async () => {
    const writeText = vi.fn<(text: string) => Promise<void>>().mockRejectedValueOnce(new Error('denied')).mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    installFakeApi(
      settingsApi(ownerStudy, {
        'POST /api/studies/1/invitations': () =>
          json({ id: 31, token: 'tok-settings', expiresAt: '2026-12-13T03:00:00Z', maxUses: 30 }, 201),
      }),
    );
    renderRoute(SETTINGS);

    fireEvent.click(await screen.findByRole('button', { name: '초대 링크 만들기' }));
    fireEvent.click(await screen.findByRole('button', { name: '링크 복사' }));

    expect(await screen.findByText('복사하지 못했어요. 링크 칸을 눌러 선택한 뒤 직접 복사해 주세요.')).toBeTruthy();
    const url = screen.getByRole<HTMLInputElement>('textbox', { name: '초대 링크' });
    expect(document.activeElement).toBe(url);
    expect([url.selectionStart, url.selectionEnd]).toEqual([0, url.value.length]);
    expect(screen.queryByRole('button', { name: '복사했어요' })).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: '링크 복사' }));
    expect(await screen.findByRole('button', { name: '복사했어요' })).toBeTruthy();
    expect(screen.queryByText(/복사하지 못했어요/)).toBeNull();
    expect(writeText).toHaveBeenLastCalledWith(url.value);
  });

  describe('초대 링크 모두 끄기 (DELETE /api/studies/{id}/invitations, 5.1)', () => {
    const INVITATIONS = '/api/studies/1/invitations';
    const created = () => json({ id: 31, token: 'tok-settings', expiresAt: '2026-12-13T03:00:00Z', maxUses: 30 }, 201);

    it('S05 후속: 한 번 더 물은 뒤 모두 끄고, 방금 만든 링크도 화면에서 치운다', async () => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          [`POST ${INVITATIONS}`]: created,
          [`DELETE ${INVITATIONS}`]: () => new Response(null, { status: 204 }),
        }),
      );
      renderRoute(SETTINGS);
      const invite = await screen.findByRole('region', { name: '초대 링크' });
      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 만들기' }));
      await within(invite).findByRole('textbox', { name: '초대 링크' });

      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 모두 끄기' }));
      expect(within(invite).getByText(/초대 링크를 모두 끌까요\?/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', INVITATIONS)).toHaveLength(0);
      fireEvent.click(within(invite).getByRole('button', { name: '모두 끄기' }));

      expect(await within(invite).findByText(/초대 링크를 모두 껐어요/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', INVITATIONS)).toHaveLength(1);
      expect(within(invite).queryByRole('textbox', { name: '초대 링크' })).toBeNull();

      // 새로 만든 링크는 쓸 수 있으니 '모두 껐어요'가 함께 보이지 않는다
      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 만들기' }));
      expect(await within(invite).findByRole('textbox', { name: '초대 링크' })).toBeTruthy();
      expect(within(invite).queryByText(/모두 껐어요/)).toBeNull();
    });

    it('S05 후속: 링크를 만드는 동안에는 끌 수 없고, 끄는 동안에는 만들 수 없다 (새 링크가 꺼진 것처럼 사라지지 않게)', async () => {
      const creating = deferred();
      const turningOff = deferred();
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          [`POST ${INVITATIONS}`]: () => creating.promise,
          [`DELETE ${INVITATIONS}`]: () => turningOff.promise,
        }),
      );
      renderRoute(SETTINGS);
      const invite = await screen.findByRole('region', { name: '초대 링크' });
      const button = (name: string) => within(invite).getByRole<HTMLButtonElement>('button', { name });

      // 만드는 동안: 확인 칸은 열 수 있어도 끄기를 보내지 못한다
      fireEvent.click(button('초대 링크 모두 끄기'));
      fireEvent.click(button('초대 링크 만들기'));
      await waitFor(() => {
        expect(button('모두 끄기').disabled).toBe(true);
      });
      fireEvent.click(button('모두 끄기'));
      expect(requestsOf(fake.requests, 'DELETE', INVITATIONS)).toHaveLength(0);
      creating.resolve(problem(500, '서버 오류'));
      await waitFor(() => {
        expect(button('모두 끄기').disabled).toBe(false);
      });

      // 끄는 동안: 새 링크를 만들지 못한다
      fireEvent.click(button('모두 끄기'));
      await waitFor(() => {
        expect(button('초대 링크 만들기').disabled).toBe(true);
      });
      fireEvent.click(button('초대 링크 만들기'));
      expect(requestsOf(fake.requests, 'POST', INVITATIONS)).toHaveLength(1);
      turningOff.resolve(new Response(null, { status: 204 }));
      expect(await within(invite).findByText(/초대 링크를 모두 껐어요/)).toBeTruthy();
      expect(button('초대 링크 만들기').disabled).toBe(false);
    });

    it('S05 후속: 그대로 두면 요청하지 않는다', async () => {
      const fake = installFakeApi(settingsApi());
      renderRoute(SETTINGS);
      const invite = await screen.findByRole('region', { name: '초대 링크' });

      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 모두 끄기' }));
      fireEvent.click(within(invite).getByRole('button', { name: '그대로 두기' }));

      expect(within(invite).getByRole('button', { name: '초대 링크 모두 끄기' })).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', INVITATIONS)).toHaveLength(0);
    });

    it('S05 후속: 끄지 못하면 껐다고 하지 않고, 만든 링크를 그대로 보여 준다', async () => {
      installFakeApi(
        settingsApi(ownerStudy, { [`POST ${INVITATIONS}`]: created, [`DELETE ${INVITATIONS}`]: () => problem(500, '서버 오류') }),
      );
      renderRoute(SETTINGS);
      const invite = await screen.findByRole('region', { name: '초대 링크' });
      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 만들기' }));
      await within(invite).findByRole('textbox', { name: '초대 링크' });

      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 모두 끄기' }));
      fireEvent.click(within(invite).getByRole('button', { name: '모두 끄기' }));

      expect(await within(invite).findByRole('alert')).toBeTruthy();
      expect(within(invite).queryByText(/모두 껐어요/)).toBeNull();
      expect(within(invite).getByRole('textbox', { name: '초대 링크' })).toBeTruthy();
    });

    it('S05 후속: 끄려는데 방장이 아니게 됐으면(403) 상세를 다시 불러와 방장이 아닌 화면을 보여 준다', async () => {
      let owner = true;
      installFakeApi(
        settingsApi(() => json(owner ? ownerStudy : { ...ownerStudy, myRole: 'MEMBER', ownerUserId: 8 }), {
          [`DELETE ${INVITATIONS}`]: () => {
            owner = false;
            return problem(403, '방장만 할 수 있어요.');
          },
        }),
      );
      renderRoute(SETTINGS);
      const invite = await screen.findByRole('region', { name: '초대 링크' });

      fireEvent.click(within(invite).getByRole('button', { name: '초대 링크 모두 끄기' }));
      fireEvent.click(within(invite).getByRole('button', { name: '모두 끄기' }));

      expect(await screen.findByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();
    });
  });

  it('S16: 혼자 쓰기 스터디는 초대·디스코드·방장 넘기기 칸을 숨기고 디스코드 상태를 조회하지 않는다 (사람이 정함 2026-11-28)', async () => {
    // 1기가 시작한 스터디: 규칙 칸이 1기 시작 전인지 알려고 오늘 현황을 받지 않아도 된다
    const solo = studyDetail(1, '혼자 풀기', { mode: 'SOLO', season: { ...activeStudy.season } });
    const fake = installFakeApi(settingsApi(solo));

    renderRoute(SETTINGS);

    expect(await screen.findByRole('button', { name: '규칙 저장' })).toBeTruthy();
    expect(screen.queryByRole('region', { name: '초대 링크' })).toBeNull();
    expect(screen.queryByRole('region', { name: '디스코드 채널' })).toBeNull();
    expect(screen.queryByRole('region', { name: '멤버와 방장 넘기기' })).toBeNull();
    expect(requestsOf(fake.requests, 'GET', '/api/studies/1/channels/discord')).toHaveLength(0);
    expect(requestsOf(fake.requests, 'GET', '/api/studies/1/today')).toHaveLength(0);
  });

  it('S16: 1기 전 혼자 쓰기 스터디도 초대·디스코드·방장 넘기기 칸을 숨기고, 오늘 현황은 규칙 칸의 적용 시점에만 받는다', async () => {
    const fake = installFakeApi(
      settingsApi(studyDetail(1, '혼자 풀기', { mode: 'SOLO' }), { 'GET /api/studies/1/today': preSeasonToday }),
    );

    renderRoute(SETTINGS);

    fireEvent.change(await screen.findByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
    expect(await screen.findByText('1기 시작일(12월 7일)부터')).toBeTruthy();
    expect(screen.queryByRole('region', { name: '초대 링크' })).toBeNull();
    expect(screen.queryByRole('region', { name: '디스코드 채널' })).toBeNull();
    expect(screen.queryByRole('region', { name: '멤버와 방장 넘기기' })).toBeNull();
    expect(requestsOf(fake.requests, 'GET', '/api/studies/1/channels/discord')).toHaveLength(0);
    expect(requestsOf(fake.requests, 'GET', '/api/studies/1/today')).toHaveLength(1);
  });

  describe('디스코드 채널 (api.md 4.4 디스코드 채널)', () => {
    it('S16: 처음 열 때 상태를 조회해, 404로 꺼졌으면 꺼짐과 마지막 오류와 다시 등록 안내를 보여 준다', async () => {
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/channels/discord': { registered: true, enabled: false, lastError: 'HTTP_404' },
        }),
      );
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      expect(await within(discord).findByText('꺼짐')).toBeTruthy();
      expect(within(discord).getByText(/마지막 오류: HTTP_404/)).toBeTruthy();
      expect(within(discord).getByText(/웹훅을 다시 만들어 등록해 주세요/)).toBeTruthy();
      expect(within(discord).queryByRole('button', { name: '테스트 게시' })).toBeNull();
    });

    it('S16: 등록하지 않았으면 그렇다고 보여 준다', async () => {
      installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      expect(await within(discord).findByText('등록하지 않았어요')).toBeTruthy();
      expect(within(discord).queryByRole('button', { name: '웹훅 지우기' })).toBeNull();
    });

    it('S16: 웹훅 주소를 등록하면 상태를 바꾸고, 입력칸을 비워 주소를 다시 보여 주지 않는다 (2.6 화면 9 주의)', async () => {
      const fake = installFakeApi(settingsApi(ownerStudy, { 'PUT /api/studies/1/channels/discord': registered }));
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      await within(discord).findByText('등록하지 않았어요');
      const input = within(discord).getByLabelText<HTMLInputElement>('디스코드 채널 웹훅 주소');
      fireEvent.change(input, { target: { value: ` ${WEBHOOK_URL} ` } });
      fireEvent.click(within(discord).getByRole('button', { name: '웹훅 등록' }));

      expect(await within(discord).findByText('게시 중')).toBeTruthy();
      expect(within(discord).getByText(/등록했어요. 웹훅 주소는 다시 보여 주지 않아요/)).toBeTruthy();
      expect(input.value).toBe('');
      expect(document.body.textContent).not.toContain('secret-token');
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/channels/discord')).toEqual({ webhookUrl: WEBHOOK_URL });
    });

    it('S16: 주소가 비어 있으면 보내지 않는다', async () => {
      const fake = installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      await within(discord).findByText('등록하지 않았어요');
      fireEvent.click(within(discord).getByRole('button', { name: '웹훅 등록' }));

      expect(within(discord).getByText('웹훅 주소를 붙여 넣어 주세요.')).toBeTruthy();
      expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/channels/discord')).toHaveLength(0);
    });

    it('S16: 공식 웹훅 주소가 아니면(400, T27) 서버 안내를 보여 주고 입력은 그대로 둔다', async () => {
      const notOfficial = '디스코드 채널 웹훅 주소(https://discord.com/api/webhooks/…)만 등록할 수 있어요.';
      installFakeApi(settingsApi(ownerStudy, { 'PUT /api/studies/1/channels/discord': () => problem(400, notOfficial) }));
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      await within(discord).findByText('등록하지 않았어요');
      const input = within(discord).getByLabelText<HTMLInputElement>('디스코드 채널 웹훅 주소');
      fireEvent.change(input, { target: { value: 'https://example.com/hook' } });
      fireEvent.click(within(discord).getByRole('button', { name: '웹훅 등록' }));

      expect(await within(discord).findByText(notOfficial)).toBeTruthy();
      expect(input.value).toBe('https://example.com/hook');
    });

    it('S16: 웹훅 지우기는 한 번 더 물은 뒤 webhookUrl null을 보낸다', async () => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/channels/discord': registered,
          'PUT /api/studies/1/channels/discord': notRegistered,
        }),
      );
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      fireEvent.click(await within(discord).findByRole('button', { name: '웹훅 지우기' }));
      expect(within(discord).getByText(/웹훅을 지울까요\?/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'PUT', '/api/studies/1/channels/discord')).toHaveLength(0);
      fireEvent.click(within(discord).getByRole('button', { name: '지우기' }));

      expect(await within(discord).findByText('등록하지 않았어요')).toBeTruthy();
      expect(await bodyOf(fake.requests, 'PUT', '/api/studies/1/channels/discord')).toEqual({ webhookUrl: null });
    });

    it('S16: 테스트 게시가 성공하면 디스코드 채널을 확인하라고 알린다', async () => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/channels/discord': registered,
          'POST /api/studies/1/channels/discord/test': registered,
        }),
      );
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      fireEvent.click(await within(discord).findByRole('button', { name: '테스트 게시' }));

      expect(await within(discord).findByText('테스트 메시지를 보냈어요. 디스코드 채널을 확인해 주세요.')).toBeTruthy();
      expect(requestsOf(fake.requests, 'POST', '/api/studies/1/channels/discord/test')).toHaveLength(1);
    });

    it.each([
      [409, 'DISCORD_NOT_REGISTERED', '등록한 웹훅이 없거나 꺼져 있어요.', true],
      [409, 'DISCORD_WEBHOOK_GONE', '테스트 게시를 보내지 못했어요. 디스코드에서 이 웹훅을 더 쓸 수 없어요.', true],
      [409, 'DISCORD_WEBHOOK_REJECTED', '디스코드가 웹훅 요청을 거절했어요. 웹훅을 다시 만들어 등록해 주세요.', true],
      [503, 'DISCORD_UNAVAILABLE', '디스코드에 지금 닿지 않아요. 잠시 뒤 다시 눌러 주세요.', false],
    ])('S16: 테스트 게시가 %i %s면 code에 맞게 안내한다 (api.md 4.4)', async (status, code, message, refetches) => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/channels/discord': registered,
          'POST /api/studies/1/channels/discord/test': () => problem(status, '서버 문장', code),
        }),
      );
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      fireEvent.click(await within(discord).findByRole('button', { name: '테스트 게시' }));

      expect(await within(discord).findByText(message)).toBeTruthy();
      if (refetches) {
        await waitFor(() => {
          expect(requestsOf(fake.requests, 'GET', '/api/studies/1/channels/discord')).toHaveLength(2);
        });
      } else {
        expect(requestsOf(fake.requests, 'GET', '/api/studies/1/channels/discord')).toHaveLength(1);
      }
    });

    it('S16: 받아 둔 상태를 다시 받다가 실패하면 마지막으로 받은 상태라고 알리고 다시 불러오기를 준다', async () => {
      let fail = false;
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/channels/discord': () => (fail ? json({}, 500) : json(registered)),
          'POST /api/studies/1/channels/discord/test': () => problem(409, '서버 문장', 'DISCORD_WEBHOOK_GONE'),
        }),
      );
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      const testButton = await within(discord).findByRole('button', { name: '테스트 게시' });
      fail = true;
      fireEvent.click(testButton);

      expect(
        await within(discord).findByText('디스코드 채널 상태를 새로 불러오지 못했어요. 아래는 마지막으로 받은 상태예요.'),
      ).toBeTruthy();
      expect(within(discord).getByText('테스트 게시를 보내지 못했어요. 디스코드에서 이 웹훅을 더 쓸 수 없어요.')).toBeTruthy();

      fail = false;
      fireEvent.click(within(discord).getByRole('button', { name: '다시 불러오기' }));
      await waitFor(() => {
        expect(within(discord).queryByText(/새로 불러오지 못했어요/)).toBeNull();
      });
    });

    it('S16: 상태를 불러오지 못하면 안내와 다시 불러오기를 보여 준다', async () => {
      installFakeApi(settingsApi(ownerStudy, { 'GET /api/studies/1/channels/discord': () => json({}, 500) }));
      renderRoute(SETTINGS);

      const discord = await screen.findByRole('region', { name: '디스코드 채널' });
      expect(await within(discord).findByText('디스코드 채널 상태를 불러오지 못했어요.')).toBeTruthy();
      expect(within(discord).getByRole('button', { name: '다시 불러오기' })).toBeTruthy();
    });
  });

  describe('멤버와 방장 넘기기', () => {
    it('S16: 멤버 목록은 오늘 현황의 멤버이고, 넘길 사람에서 나는 뺀다', async () => {
      installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const list = await within(members).findByRole('list', { name: '멤버' });
      expect(within(list).getByText('octo-friend')).toBeTruthy();
      expect(within(list).getByText(me.githubLogin)).toBeTruthy();
      const select = within(members).getByLabelText<HTMLSelectElement>('새 방장');
      const options = Array.from(select.options).map((option) => option.textContent);
      expect(options).toContain('octo-friend');
      expect(options).toContain('octo-two');
      expect(options).not.toContain(me.githubLogin);
    });

    it('S16: 지금 멤버가 아닌 사람(active 거짓, 오늘 나감)은 멤버 목록과 넘길 사람 모두에 없다 (api.md 4.4)', async () => {
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': studyDayStatus({
            members: [
              dayMember(me.id, me.githubLogin, { role: 'OWNER' }),
              dayMember(8, 'octo-left', { active: false }),
              dayMember(9, 'octo-two'),
            ],
          }),
        }),
      );
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const list = await within(members).findByRole('list', { name: '멤버' });
      expect(within(list).queryByText('octo-left')).toBeNull();
      expect(within(list).getByText('octo-two')).toBeTruthy();
      const select = within(members).getByLabelText<HTMLSelectElement>('새 방장');
      expect(Array.from(select.options).map((option) => option.text)).toEqual(['octo-two']);
    });

    it('S16: 400으로 뺀 사람은 명단을 새로 받은 뒤에는 active를 따른다 (나갔으면 빠지고, 다시 가입하면 넘길 사람에 다시 보인다)', async () => {
      let todayCalls = 0;
      const owner = dayMember(me.id, me.githubLogin, { role: 'OWNER' });
      const friendLeft = studyDayStatus({ members: [owner, dayMember(8, 'octo-friend', { active: false }), dayMember(9, 'octo-two')] });
      const friendBack = studyDayStatus({ members: [owner, dayMember(8, 'octo-friend', { solvedCount: 1 }), dayMember(9, 'octo-two')] });
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return json(todayCalls === 1 ? today : todayCalls === 2 ? friendLeft : friendBack);
          },
          'PATCH /api/studies/1': () => problem(400, '위임할 사람이 이 스터디의 멤버가 아니에요.'),
        }),
      );
      const { queryClient } = renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const options = () =>
        Array.from(within(members).getByLabelText<HTMLSelectElement>('새 방장').options).map((option) => option.text);
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));
      expect(await within(members).findByText('위임할 사람이 이 스터디의 멤버가 아니에요.')).toBeTruthy();
      // 400 뒤에 다시 받은 명단(나갔다고 함)이 캐시에 들어올 때까지 기다린다
      await waitFor(() => {
        expect(queryClient.getQueryState(studyDayQueryKey(1, 'today'))?.dataUpdateCount).toBe(2);
      });
      expect(options()).toEqual(['octo-two']);

      // 그 사람이 다시 가입해 다음에 받은 명단에서 참이면 다시 넘길 수 있다
      await queryClient.invalidateQueries({ queryKey: studyDayQueryKey(1, 'today') });

      await waitFor(() => {
        expect(options()).toEqual(['octo-friend', 'octo-two']);
      });
      expect(within(within(members).getByRole('list', { name: '멤버' })).getByText('octo-friend')).toBeTruthy();
    });

    it('S16: 넘기는 동안 받은 명단이 이미 나갔다고 했어도, 400 뒤에 받은 명단에서 다시 가입했으면 넘길 사람에 다시 보인다', async () => {
      let todayCalls = 0;
      const pending = deferred();
      const owner = dayMember(me.id, me.githubLogin, { role: 'OWNER' });
      const friendLeft = studyDayStatus({ members: [owner, dayMember(8, 'octo-friend', { active: false }), dayMember(9, 'octo-two')] });
      const friendBack = studyDayStatus({ members: [owner, dayMember(8, 'octo-friend', { solvedCount: 1 }), dayMember(9, 'octo-two')] });
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return json(todayCalls === 1 ? today : todayCalls === 2 ? friendLeft : friendBack);
          },
          'PATCH /api/studies/1': () => pending.promise,
        }),
      );
      const { queryClient } = renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const options = () =>
        Array.from(within(members).getByLabelText<HTMLSelectElement>('새 방장').options).map((option) => option.text);
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));
      // 보내는 동안 다시 받은 명단이 그 사람이 나갔다고 알려 준다
      await queryClient.invalidateQueries({ queryKey: studyDayQueryKey(1, 'today') });
      await waitFor(() => {
        expect(options()).toEqual(['octo-two']);
      });

      pending.resolve(problem(400, '위임할 사람이 이 스터디의 멤버가 아니에요.'));
      expect(await within(members).findByText('위임할 사람이 이 스터디의 멤버가 아니에요.')).toBeTruthy();

      // 400 뒤에 다시 받은 명단에서 참이면(다시 가입) 넘길 사람에 보인다
      await waitFor(() => {
        expect(options()).toEqual(['octo-friend', 'octo-two']);
      });
      expect(todayCalls).toBe(3);
    });

    it('S16: 400 뒤 다시 받는 동안에는 그 사람을 빼고, 다시 받은 명단이 그사이 다시 가입했다고(참) 하면 내용이 400 때와 같아도 다시 보인다', async () => {
      let todayCalls = 0;
      const refetched = deferred();
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return todayCalls === 1 ? json(today) : refetched.promise;
          },
          'PATCH /api/studies/1': () => problem(400, '위임할 사람이 이 스터디의 멤버가 아니에요.'),
        }),
      );
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const options = () =>
        Array.from(within(members).getByLabelText<HTMLSelectElement>('새 방장').options).map((option) => option.text);
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));
      expect(await within(members).findByText('위임할 사람이 이 스터디의 멤버가 아니에요.')).toBeTruthy();
      await waitFor(() => {
        expect(todayCalls).toBe(2);
      });
      expect(options()).toEqual(['octo-two']);

      // 고른 뒤 나갔다가 다시 받기가 오기 전에 같은 날 다시 가입했고 다른 변화는 없다: 다시 받은 명단이 400 때와 내용이 같다
      refetched.resolve(json(today));

      await waitFor(() => {
        expect(options()).toEqual(['octo-friend', 'octo-two']);
      });
    });

    it('S16: 한 번 더 물은 뒤 ownerUserId를 보내고, 넘긴 뒤에는 방장이 아닌 화면이 된다 (PATCH /api/studies/{id})', async () => {
      const fake = installFakeApi(
        settingsApi(ownerStudy, { 'PATCH /api/studies/1': { ...ownerStudy, myRole: 'MEMBER', ownerUserId: 8 } }),
      );
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.change(within(members).getByLabelText('새 방장'), { target: { value: '8' } });
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      expect(within(members).getByText(/정말 octo-friend에게 방장을 넘길까요\?/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'PATCH', '/api/studies/1')).toHaveLength(0);
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));

      expect(await screen.findByText('octo-friend에게 방장을 넘겼어요.')).toBeTruthy();
      expect(screen.getByText(/방장만 스터디 설정을 바꿀 수 있어요/)).toBeTruthy();
      expect(await bodyOf(fake.requests, 'PATCH', '/api/studies/1')).toEqual({ ownerUserId: 8 });
    });

    it('S05 후속: 넘기기를 물을 때 전에 만든 초대 링크가 모두 꺼진다고 알린다 (R14)', async () => {
      installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));

      expect(within(members).getByText(/전에 만든 초대 링크는 모두 꺼져요/)).toBeTruthy();
    });

    it('S16: 넘기기를 물을 때 그대로 두면 요청하지 않는다', async () => {
      const fake = installFakeApi(settingsApi());
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '그대로 두기' }));

      expect(within(members).getByRole('button', { name: '방장 넘기기' })).toBeTruthy();
      expect(requestsOf(fake.requests, 'PATCH', '/api/studies/1')).toHaveLength(0);
    });

    it('S16: 400 뒤 다시 받기가 실패하면 그 사람을 계속 뺀다', async () => {
      let todayCalls = 0;
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return todayCalls === 1 ? json(today) : problem(500, '잠시 뒤 다시 시도해 주세요.');
          },
          'PATCH /api/studies/1': () => problem(400, '위임할 사람이 이 스터디의 멤버가 아니에요.'),
        }),
      );
      const { queryClient } = renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      const options = () =>
        Array.from(within(members).getByLabelText<HTMLSelectElement>('새 방장').options).map((option) => option.text);
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));
      expect(await within(members).findByText('위임할 사람이 이 스터디의 멤버가 아니에요.')).toBeTruthy();
      // 400 뒤에 다시 받기가 실패할 때까지 기다린다. 받은 명단은 400 때 그대로다
      await waitFor(() => {
        expect(queryClient.getQueryState(studyDayQueryKey(1, 'today'))?.errorUpdateCount).toBe(1);
      });

      expect(options()).toEqual(['octo-two']);
      expect(within(within(members).getByRole('list', { name: '멤버' })).queryByText('octo-friend')).toBeNull();
    });

    it('S16: 넘길 사람이 이미 나갔으면(400) 서버 안내를 보여 주고, 그 사람을 목록과 넘길 사람에서 뺀다', async () => {
      let todayCalls = 0;
      const friendLeft = studyDayStatus({
        members: [
          dayMember(me.id, me.githubLogin, { role: 'OWNER' }),
          dayMember(8, 'octo-friend', { active: false }),
          dayMember(9, 'octo-two'),
        ],
      });
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return json(todayCalls === 1 ? today : friendLeft);
          },
          'PATCH /api/studies/1': () => problem(400, '위임할 사람이 이 스터디의 멤버가 아니에요.'),
        }),
      );
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      fireEvent.click(within(members).getByRole('button', { name: '넘기기' }));

      expect(await within(members).findByText('위임할 사람이 이 스터디의 멤버가 아니에요.')).toBeTruthy();
      // 오늘 현황 명단에는 오늘 나간 사람도 남아 있고(R14) 다시 받으면 거짓이다. 400을 받은 사람은 화면에서 뺀다
      const select = within(members).getByLabelText<HTMLSelectElement>('새 방장');
      expect(Array.from(select.options).map((option) => option.text)).toEqual(['octo-two']);
      expect(within(within(members).getByRole('list', { name: '멤버' })).queryByText('octo-friend')).toBeNull();
      expect(await bodyOf(fake.requests, 'PATCH', '/api/studies/1')).toEqual({ ownerUserId: 8 });
    });

    it('S16: 넘기기를 묻는 동안 그 멤버가 명단에서 빠지면 묻기를 닫고 다시 고르게 한다 (다른 멤버에게 보내지 않는다)', async () => {
      let todayCalls = 0;
      const withoutFriend = studyDayStatus({
        members: [dayMember(me.id, me.githubLogin, { role: 'OWNER' }), dayMember(9, 'octo-two')],
      });
      const fake = installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': () => {
            todayCalls += 1;
            return json(todayCalls === 1 ? today : withoutFriend);
          },
        }),
      );
      const { queryClient } = renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByLabelText('새 방장');
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      expect(within(members).getByText(/정말 octo-friend에게 방장을 넘길까요\?/)).toBeTruthy();

      await queryClient.invalidateQueries({ queryKey: studyDayQueryKey(1, 'today') });

      expect(await within(members).findByText('넘기려던 멤버가 목록에서 빠졌어요. 다시 골라 주세요.')).toBeTruthy();
      expect(within(members).queryByText(/정말 octo-two에게/)).toBeNull();
      expect(within(members).queryByRole('button', { name: '넘기기' })).toBeNull();
      expect(requestsOf(fake.requests, 'PATCH', '/api/studies/1')).toHaveLength(0);

      // 다시 묻기는 지금 고른 사람으로
      fireEvent.click(within(members).getByRole('button', { name: '방장 넘기기' }));
      expect(within(members).getByText(/정말 octo-two에게 방장을 넘길까요\?/)).toBeTruthy();
      expect(within(members).queryByText('넘기려던 멤버가 목록에서 빠졌어요. 다시 골라 주세요.')).toBeNull();
    });

    it('S16: 넘길 멤버가 없으면 초대 링크로 멤버를 먼저 모으라고 안내한다', async () => {
      installFakeApi(
        settingsApi(ownerStudy, {
          'GET /api/studies/1/today': studyDayStatus({ members: [dayMember(me.id, me.githubLogin, { role: 'OWNER' })] }),
        }),
      );
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      expect(await within(members).findByText(/넘길 멤버가 없어요/)).toBeTruthy();
      expect(within(members).queryByRole('button', { name: '방장 넘기기' })).toBeNull();
    });
  });

  describe('멤버 내보내기 (DELETE /api/studies/{id}/members/{userId}, R14)', () => {
    const REMOVE = '/api/studies/1/members/8';
    const noContent = () => new Response(null, { status: 204 });

    async function membersSection() {
      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      await within(members).findByRole('button', { name: 'octo-friend 내보내기' });
      return members;
    }

    it('S23: 다시 가입할 수 없다고 한 번 더 물은 뒤 내보내고, 명단과 넘길 사람에서 뺀다', async () => {
      let removed = false;
      const fake = installFakeApi(
        settingsApi(activeStudy, {
          [`DELETE ${REMOVE}`]: () => {
            removed = true;
            return noContent();
          },
          'GET /api/studies/1/today': () =>
            json({ ...today, members: today.members.map((member) => (removed && member.userId === 8 ? { ...member, active: false } : member)) }),
        }),
      );
      renderRoute(SETTINGS);
      const members = await membersSection();

      fireEvent.click(within(members).getByRole('button', { name: 'octo-friend 내보내기' }));
      expect(within(members).getByText(/정말 octo-friend 님을 내보낼까요\? 이 스터디에 다시 가입할 수 없어요/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', REMOVE)).toHaveLength(0);
      fireEvent.click(within(members).getByRole('button', { name: '내보내기' }));

      expect(await within(members).findByText('octo-friend 님을 내보냈어요.')).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', REMOVE)).toHaveLength(1);
      expect(within(members).queryByRole('button', { name: 'octo-friend 내보내기' })).toBeNull();
      expect(within(within(members).getByLabelText('새 방장')).queryByText('octo-friend')).toBeNull();
      expect(within(members).getByRole('button', { name: 'octo-two 내보내기' })).toBeTruthy();
    });

    it('S23: 방장 자신에게는 내보내기가 없고, 그대로 두면 요청하지 않는다', async () => {
      const fake = installFakeApi(settingsApi(activeStudy));
      renderRoute(SETTINGS);
      const members = await membersSection();

      expect(within(members).queryByRole('button', { name: `${me.githubLogin} 내보내기` })).toBeNull();
      fireEvent.click(within(members).getByRole('button', { name: 'octo-friend 내보내기' }));
      fireEvent.click(within(members).getByRole('button', { name: '그대로 두기' }));

      expect(within(members).getByRole('button', { name: 'octo-friend 내보내기' })).toBeTruthy();
      expect(requestsOf(fake.requests, 'DELETE', REMOVE)).toHaveLength(0);
    });

    it('S23: 이미 나간 사람이면(404) 서버 안내를 보여 주고 명단에서 뺀다', async () => {
      let asked = false;
      installFakeApi(
        settingsApi(activeStudy, {
          [`DELETE ${REMOVE}`]: () => {
            asked = true;
            return problem(404, '이 스터디의 멤버가 아니에요.');
          },
          'GET /api/studies/1/today': () =>
            json({ ...today, members: today.members.filter((member) => !asked || member.userId !== 8) }),
        }),
      );
      renderRoute(SETTINGS);
      const members = await membersSection();

      fireEvent.click(within(members).getByRole('button', { name: 'octo-friend 내보내기' }));
      fireEvent.click(within(members).getByRole('button', { name: '내보내기' }));

      expect(await within(members).findByText('이 스터디의 멤버가 아니에요.')).toBeTruthy();
      expect(within(members).queryByRole('button', { name: 'octo-friend 내보내기' })).toBeNull();
    });
  });

  describe('스터디 닫기 (POST·DELETE /api/studies/{id}/closing, R14)', () => {
    const CLOSING = '/api/studies/1/closing';
    const closingStudy = { ...activeStudy, closingDay: '2026-12-12', season: { ...activeStudy.season, endDay: '2026-12-12' } } satisfies Detail;
    const closedStudy = { ...closingStudy, status: 'CLOSED', season: { ...closingStudy.season, status: 'SETTLING' } } satisfies Detail;

    it('S23: 한 번 더 물은 뒤 닫기를 예약하고, 규칙·초대 칸을 숨기고 닫히는 날과 취소를 보여 준다', async () => {
      let detail: Detail = activeStudy;
      const fake = installFakeApi(
        settingsApi(() => json(detail), {
          [`POST ${CLOSING}`]: () => {
            detail = closingStudy;
            return json(detail);
          },
          [`DELETE ${CLOSING}`]: () => {
            detail = activeStudy;
            return json(detail);
          },
        }),
      );
      renderRoute(SETTINGS);

      const closing = await screen.findByRole('region', { name: '스터디 닫기' });
      fireEvent.click(within(closing).getByRole('button', { name: '스터디 닫기' }));
      expect(within(closing).getByText(/정말 닫을까요\?/)).toBeTruthy();
      expect(requestsOf(fake.requests, 'POST', CLOSING)).toHaveLength(0);
      fireEvent.click(within(closing).getByRole('button', { name: '오늘까지 하고 닫기' }));

      expect(await screen.findByText(/12월 12일까지 하고 닫히는 스터디예요/)).toBeTruthy();
      expect(screen.queryByRole('region', { name: '규칙' })).toBeNull();
      expect(screen.queryByRole('region', { name: '초대 링크' })).toBeNull();
      expect(screen.getByRole('region', { name: '멤버와 방장 넘기기' })).toBeTruthy();

      fireEvent.click(within(closing).getByRole('button', { name: '닫기 취소' }));

      expect(await within(closing).findByText('닫기를 취소했어요.')).toBeTruthy();
      expect(screen.getByRole('region', { name: '규칙' })).toBeTruthy();
      expect(screen.getByRole('region', { name: '초대 링크' })).toBeTruthy();
      expect(screen.queryByText(/까지 하고 닫히는 스터디예요/)).toBeNull();
    });

    it('S23: 그대로 두면 요청하지 않는다', async () => {
      const fake = installFakeApi(settingsApi(activeStudy));
      renderRoute(SETTINGS);

      const closing = await screen.findByRole('region', { name: '스터디 닫기' });
      fireEvent.click(within(closing).getByRole('button', { name: '스터디 닫기' }));
      fireEvent.click(within(closing).getByRole('button', { name: '그대로 두기' }));

      expect(within(closing).getByRole('button', { name: '스터디 닫기' })).toBeTruthy();
      expect(requestsOf(fake.requests, 'POST', CLOSING)).toHaveLength(0);
    });

    it('S23: 취소하려는데 그날이 이미 끝났으면(409 STUDY_CLOSED) 서버 안내를 보여 주고 상세를 다시 받아 닫힌 화면이 된다', async () => {
      let detail: Detail = closingStudy;
      installFakeApi(
        settingsApi(() => json(detail), {
          [`DELETE ${CLOSING}`]: () => {
            detail = closedStudy;
            return problem(409, '닫힌 스터디라 할 수 없어요.', 'STUDY_CLOSED');
          },
        }),
      );
      renderRoute(SETTINGS);

      const closing = await screen.findByRole('region', { name: '스터디 닫기' });
      fireEvent.click(within(closing).getByRole('button', { name: '닫기 취소' }));

      expect(await within(closing).findByText('닫힌 스터디라 할 수 없어요.')).toBeTruthy();
      expect(await screen.findByText(/닫힌 스터디예요. 12월 12일까지의 풀이만 세요/)).toBeTruthy();
      expect(within(closing).queryByRole('button', { name: '닫기 취소' })).toBeNull();
    });

    it('S23: 닫힌 스터디는 규칙·초대·내보내기가 없고, 방장은 넘길 수 있다', async () => {
      installFakeApi(settingsApi(closedStudy));
      renderRoute(SETTINGS);

      const members = await screen.findByRole('region', { name: '멤버와 방장 넘기기' });
      expect(await within(members).findByRole('button', { name: '방장 넘기기' })).toBeTruthy();
      expect(within(members).queryByRole('button', { name: /내보내기/ })).toBeNull();
      expect(screen.queryByRole('region', { name: '규칙' })).toBeNull();
      expect(screen.queryByRole('region', { name: '초대 링크' })).toBeNull();
      expect(within(screen.getByRole('region', { name: '스터디 닫기' })).queryByRole('button')).toBeNull();
    });

    it('S23 (R15): 혼자 쓰기 스터디도 닫을 수 있고 내보내기는 없다', async () => {
      installFakeApi(settingsApi({ ...activeStudy, mode: 'SOLO' }));
      renderRoute(SETTINGS);

      const closing = await screen.findByRole('region', { name: '스터디 닫기' });
      expect(within(closing).getByRole('button', { name: '스터디 닫기' })).toBeTruthy();
      expect(screen.queryByRole('button', { name: /내보내기/ })).toBeNull();
    });
  });
});
