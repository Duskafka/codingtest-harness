import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import { studyDetailQueryKey } from '../studies/queries';
import { defaultRule, me, studyDetail, studyPage } from '../test/fixtures';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const DETAIL = '/studies/1';
const memberStudy = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, memberCount: 3 });
const ownerStudy = studyDetail(1, '알고리즘 아침반', { memberCount: 3 });

function detailApi(detail: Schemas['StudyDetailResponse'] = memberStudy, extra: Record<string, unknown> = {}) {
  return { 'GET /api/me': me, 'GET /api/studies/1': detail, 'GET /api/studies': studyPage([]), ...extra };
}

function ruleVersion(id: number, effectiveFrom: string, overrides: Partial<Schemas['RuleResponse']> = {}) {
  return { ...defaultRule, id, effectiveFrom, reminderOffsetMinutes: 120, ...overrides } satisfies Schemas['RuleResponse'];
}

function find(requests: Request[], method: string, path: string) {
  return requests.find((request) => request.method === method && new URL(request.url).pathname === path);
}

describe('스터디 상세 (/studies/{id}, 규칙 변경 알림의 화면 경로)', () => {
  it('S16: 스터디 이름, 모드, 기수, 멤버 수, 지금 규칙과 알림 시각을 보여 준다 (product.md 2.6 화면 경로)', async () => {
    installFakeApi(detailApi());

    renderRoute(DETAIL);

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();
    expect(screen.getByText('스터디 상세')).toBeTruthy();
    expect(screen.getByText(/그룹 스터디/)).toBeTruthy();
    expect(screen.getByText(/1기 12월 7일 ~ 1월 3일/)).toBeTruthy();
    expect(screen.getByText(/시작 전/)).toBeTruthy();
    expect(screen.getByText(/멤버 3\/30명/)).toBeTruthy();
    const rules = screen.getByRole('region', { name: '지금 규칙' });
    expect(within(rules).getByText('하루 1문제')).toBeTruthy();
    expect(within(rules).getByText('하루 기준 시각 00:00, 유예 30분')).toBeTruthy();
    expect(within(rules).getByText('마감 120분 전에 아직 못 푼 사람에게 알림')).toBeTruthy();
  });

  it('S16: 예정된 규칙 변경을 적용 시작일 순서로, 앞 버전에서 바뀐 항목과 함께 보여 준다 (S16 만들 것 2-5, R2)', async () => {
    installFakeApi(
      detailApi({
        ...memberStudy,
        upcomingRules: [
          ruleVersion(502, '2026-12-13', { dailyGoal: 2 }),
          ruleVersion(503, '2027-01-04', { dailyGoal: 2, dayBoundary: '02:00', penaltyType: 'FINE', fineAmount: 2000 }),
        ],
      }),
    );

    renderRoute(DETAIL);

    const upcoming = await screen.findByRole('region', { name: '예정된 규칙 변경' });
    const text = upcoming.textContent;
    expect(text.indexOf('12월 13일부터')).toBeLessThan(text.indexOf('1월 4일부터'));
    expect(within(upcoming).getByText('하루 목표 1문제 → 2문제')).toBeTruthy();
    expect(within(upcoming).getByText('하루 기준 시각 00:00 → 02:00')).toBeTruthy();
    expect(within(upcoming).getByText('벌금 없음 → 실패 한 번에 벌금 2,000원')).toBeTruthy();
    // 둘째 버전은 첫째 버전과 비교한다. 하루 목표는 첫째에서 이미 바뀌어 다시 나오지 않는다
    expect(within(upcoming).getAllByText(/^하루 목표/)).toHaveLength(1);
    expect(within(upcoming).getByText('하루 기준 시각이 바뀌어 1월 4일 하루는 26시간이에요.')).toBeTruthy();
  });

  it('S16: 예정 버전이 앞 예정 버전과 같으면 앞 버전과 같다고 쓴다', async () => {
    installFakeApi(
      detailApi({
        ...memberStudy,
        upcomingRules: [ruleVersion(502, '2026-12-13', { dailyGoal: 2 }), ruleVersion(503, '2027-01-04', { dailyGoal: 2 })],
      }),
    );

    renderRoute(DETAIL);

    const upcoming = await screen.findByRole('region', { name: '예정된 규칙 변경' });
    expect(await within(upcoming).findByText('앞 버전과 같아요.')).toBeTruthy();
    expect(within(upcoming).queryByText('지금 규칙과 같아요.')).toBeNull();
  });

  it('S16: 하루 기준 시각을 앞당기면 그날 하루가 24시간보다 짧다고 알린다 (R2 18~30시간)', async () => {
    installFakeApi(
      detailApi({
        ...memberStudy,
        rule: ruleVersion(501, '2026-12-07', { dayBoundary: '05:30' }),
        upcomingRules: [ruleVersion(502, '2027-01-04', { dayBoundary: '00:00' })],
      }),
    );

    renderRoute(DETAIL);

    expect(await screen.findByText('하루 기준 시각이 바뀌어 1월 4일 하루는 18시간 30분이에요.')).toBeTruthy();
  });

  it('S16: 예정된 변경이 없으면 없다고 알리고, 규칙을 바꾸면 언제부터 적용되는지 안내한다 (R2)', async () => {
    installFakeApi(detailApi());

    renderRoute(DETAIL);

    expect(await screen.findByText('예정된 규칙 변경이 없어요.')).toBeTruthy();
    expect(screen.getByText(/하루 목표·유예·쉬는 요일·알림 시각·수동 인증 방식은 다음 스터디 일부터/)).toBeTruthy();
    expect(screen.getByText(/하루 기준 시각·기수 길이·기수당 면제권·벌금은 다음 기수부터/)).toBeTruthy();
    expect(screen.getByText(/1기가 시작하기 전에 바꾸면 모든 항목이 1기 시작일부터/)).toBeTruthy();
    expect(screen.getByText(/18~30시간/)).toBeTruthy();
  });

  it('S16: 오늘 현황 링크가 있고, 설정 링크는 방장에게만 보인다', async () => {
    installFakeApi(detailApi());
    const { unmount } = renderRoute(DETAIL);

    const today = await screen.findByRole('link', { name: '오늘 현황' });
    expect(today.getAttribute('href')).toBe('/studies/1/today');
    expect(screen.queryByRole('link', { name: '스터디 설정' })).toBeNull();
    unmount();

    installFakeApi(detailApi(ownerStudy));
    renderRoute(DETAIL);

    const settings = await screen.findByRole('link', { name: '스터디 설정' });
    expect(settings.getAttribute('href')).toBe('/studies/1/settings');
  });

  it('S26: 기록 링크가 있다 (사람이 정함 2026-12-23)', async () => {
    installFakeApi(detailApi());

    renderRoute(DETAIL);

    expect((await screen.findByRole('link', { name: '기록' })).getAttribute('href')).toBe('/studies/1/stats');
  });

  it('S27: 기수 요약 링크가 있다 (화면 14)', async () => {
    installFakeApi(detailApi());

    renderRoute(DETAIL);

    expect((await screen.findByRole('link', { name: '기수 요약' })).getAttribute('href')).toBe('/studies/1/season');
  });

  it('S16: 멤버는 한 번 더 물은 뒤 스터디를 나가고 홈으로 간다. 그 스터디의 캐시는 지운다 (DELETE /api/studies/{id}/members/me)', async () => {
    const fake = installFakeApi(
      detailApi(memberStudy, { 'DELETE /api/studies/1/members/me': () => new Response(null, { status: 204 }) }),
    );
    const { router, queryClient } = renderRoute(DETAIL);

    fireEvent.click(await screen.findByRole('button', { name: '스터디 나가기' }));
    expect(screen.getByText(/정말 나갈까요\?/)).toBeTruthy();
    // 오늘이 판정하는 날일 때만 그날을 판정한다 (R9, R14). 초대 링크는 만료·사용 횟수 안에서 다시 쓸 수 있다
    expect(screen.getByText(/오늘이 판정하는 날이면 나가기 전까지 센 풀이로 판정해요/)).toBeTruthy();
    expect(screen.getByText(/다시 들어오려면 초대 링크가 필요해요/)).toBeTruthy();
    expect(find(fake.requests, 'DELETE', '/api/studies/1/members/me')).toBeUndefined();
    fireEvent.click(screen.getByRole('button', { name: '나가기' }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/');
    });
    expect(find(fake.requests, 'DELETE', '/api/studies/1/members/me')).toBeDefined();
    expect(queryClient.getQueryData(studyDetailQueryKey(1))).toBeUndefined();
    expect(await screen.findByRole('heading', { name: '내 스터디' })).toBeTruthy();
  });

  it('S16: 나가기를 물을 때 그대로 두면 요청하지 않는다', async () => {
    const fake = installFakeApi(detailApi());
    renderRoute(DETAIL);

    fireEvent.click(await screen.findByRole('button', { name: '스터디 나가기' }));
    fireEvent.click(screen.getByRole('button', { name: '그대로 두기' }));

    expect(screen.getByRole('button', { name: '스터디 나가기' })).toBeTruthy();
    expect(find(fake.requests, 'DELETE', '/api/studies/1/members/me')).toBeUndefined();
  });

  it('S16: 나가지 못하면 서버 안내를 보여 주고 화면에 남는다', async () => {
    installFakeApi(
      detailApi(memberStudy, { 'DELETE /api/studies/1/members/me': () => problem(500, '잠시 뒤 다시 시도해 주세요.') }),
    );
    const { router } = renderRoute(DETAIL);

    fireEvent.click(await screen.findByRole('button', { name: '스터디 나가기' }));
    fireEvent.click(screen.getByRole('button', { name: '나가기' }));

    expect(await screen.findByText('잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
    expect(router.state.location.pathname).toBe(DETAIL);
  });

  it('S16: 방장에게는 나가기 대신 방장을 넘긴 뒤 나갈 수 있다는 안내를 보여 준다 (서버는 방장 탈퇴를 409로 거절)', async () => {
    installFakeApi(detailApi(ownerStudy));

    renderRoute(DETAIL);

    expect(await screen.findByText(/방장은 스터디 설정에서 다른 멤버에게 방장을 넘긴 뒤에 나갈 수 있어요/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: '스터디 나가기' })).toBeNull();
  });

  it('S16: 혼자 쓰기 스터디는 모드를 혼자 쓰기로 보여 주고, 방장 한 명뿐이라 나갈 수 없다고 안내한다', async () => {
    installFakeApi(detailApi(studyDetail(1, '혼자 풀기', { mode: 'SOLO' })));

    renderRoute(DETAIL);

    expect(await screen.findByText('혼자 쓰기')).toBeTruthy();
    expect(screen.getByText('혼자 쓰기 스터디는 방장 한 명뿐이라 나갈 수 없어요.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '스터디 나가기' })).toBeNull();
  });

  it('S16: 멤버가 아니거나 없는 스터디면 찾지 못했다고 알린다 (404)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies/1': () => problem(404, '스터디를 찾을 수 없어요.') });

    renderRoute(DETAIL);

    expect(await screen.findByText('스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.')).toBeTruthy();
    expect(screen.getByRole('heading', { name: '스터디 상세' })).toBeTruthy();
  });

  it('S16: 받아 둔 상세를 다시 받다가 실패하면 마지막으로 받은 내용이라고 알리고 다시 불러오기를 준다', async () => {
    let fail = false;
    const fake = installFakeApi(detailApi(memberStudy, { 'GET /api/studies/1': () => (fail ? json({}, 500) : json(memberStudy)) }));
    const { queryClient } = renderRoute(DETAIL);
    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();

    fail = true;
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(1) });

    expect(
      await screen.findByText('스터디 정보를 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.'),
    ).toBeTruthy();
    expect(screen.getByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();

    fail = false;
    const calls = fake.requests.filter((request) => new URL(request.url).pathname === '/api/studies/1').length;
    fireEvent.click(screen.getByRole('button', { name: '다시 불러오기' }));
    await waitFor(() => {
      expect(screen.queryByText(/새로 불러오지 못했어요/)).toBeNull();
    });
    expect(fake.requests.filter((request) => new URL(request.url).pathname === '/api/studies/1').length).toBe(calls + 1);
  });

  it('S16: 받아 둔 상세가 있어도 다시 받을 때 404면(탈퇴 등) 찾지 못했다고 알린다', async () => {
    let gone = false;
    installFakeApi(
      detailApi(memberStudy, {
        'GET /api/studies/1': () => (gone ? problem(404, '스터디를 찾을 수 없어요.') : json(memberStudy)),
      }),
    );
    const { queryClient } = renderRoute(DETAIL);
    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();

    gone = true;
    void queryClient.invalidateQueries({ queryKey: studyDetailQueryKey(1) });

    expect(await screen.findByText('스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.')).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeNull();
  });

  it('S16: 상세를 불러오지 못하면(서버 오류) 안내를 보여 준다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies/1': () => json({ detail: '서버 오류' }, 500) });

    renderRoute(DETAIL);

    expect(await screen.findByRole('alert')).toBeTruthy();
    expect(screen.getByRole('heading', { name: '스터디 상세' })).toBeTruthy();
  });

  it('S23: 닫기를 예약하면 멤버에게 닫히는 날을 알리고 예정된 규칙 변경 칸을 숨긴다', async () => {
    installFakeApi(detailApi({ ...memberStudy, closingDay: '2026-12-12' }));

    renderRoute(DETAIL);

    expect(await screen.findByText(/12월 12일까지 하고 닫히는 스터디예요/)).toBeTruthy();
    expect(screen.queryByRole('region', { name: '예정된 규칙 변경' })).toBeNull();
    expect(screen.getByRole('button', { name: '스터디 나가기' })).toBeTruthy();
  });

  it('S23: 닫힌 스터디는 닫혔다고 알리고 마지막 규칙을 보여 준다. 시작하지 않은 기수는 시작 안 함이다', async () => {
    installFakeApi(
      detailApi({ ...memberStudy, status: 'CLOSED', closingDay: '2026-12-05', season: { ...memberStudy.season, status: 'CANCELLED' } }),
    );

    renderRoute(DETAIL);

    expect(await screen.findByText(/닫힌 스터디예요. 12월 5일까지의 풀이만 세요/)).toBeTruthy();
    expect(screen.getByRole('region', { name: '마지막 규칙' })).toBeTruthy();
    expect(screen.getByText(/시작 안 함/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '정산' })).toBeTruthy();
  });
});
