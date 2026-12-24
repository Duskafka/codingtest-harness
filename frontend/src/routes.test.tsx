import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { installFakeApi, loggedOut } from './test/fakeApi';
import { renderRoute } from './test/render';

describe('화면 경로', () => {
  it.each([
    ['/studies/1', '스터디 상세'],
    ['/studies/1/today', '오늘 현황'],
    ['/studies/1/days/2026-11-30', '그날 상세'],
    ['/studies/1/settings', '스터디 설정'],
  ])('S16: 알림·카드·디스코드 링크의 화면 경로 %s가 열린다 (product.md 2.6 화면 경로)', async (path, title) => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute(path);

    expect(await screen.findByRole('heading', { name: title })).toBeTruthy();
    expect(screen.queryByText('없는 화면이에요.')).toBeNull();
  });

  it('S16: 스터디 만들기 화면 경로 /studies/new가 열린다 (화면 3, 경로는 에이전트가 정함)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/studies/new');

    expect(await screen.findByRole('heading', { name: '스터디 만들기' })).toBeTruthy();
  });

  it('S16: GitHub 연결 화면 경로 /github가 열린다 (화면 5, 묶음 3 전까지 준비 중, 사람이 정함 2026-12-06)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/github');

    expect(await screen.findByRole('heading', { name: 'GitHub 연결' })).toBeTruthy();
  });

  it('S16: 내 풀이 화면 경로 /solves가 열린다 (화면 7, 사람이 정함 2026-12-12)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/solves');

    expect(await screen.findByRole('heading', { name: '내 풀이' })).toBeTruthy();
    expect(screen.queryByText('없는 화면이에요.')).toBeNull();
  });

  it('S16: 알림 설정 화면 경로 /notifications가 열린다 (화면 10, 사람이 정함 2026-12-14)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/notifications');

    expect(await screen.findByRole('heading', { name: '알림 설정' })).toBeTruthy();
    expect(screen.queryByText('없는 화면이에요.')).toBeNull();
  });

  it('S22: 이의 알림의 화면 경로 /studies/{id}/appeals가 열린다 (화면 12, 사람이 정함 2026-12-22)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/studies/1/appeals');

    expect(await screen.findByRole('heading', { name: '이의함' })).toBeTruthy();
    expect(screen.queryByText('없는 화면이에요.')).toBeNull();
  });

  it('S26: 기록·통계 화면 경로 /studies/{id}/stats가 열린다 (화면 13, 사람이 정함 2026-12-23)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/studies/1/stats');

    expect(await screen.findByRole('heading', { name: '기록' })).toBeTruthy();
    expect(screen.queryByText('없는 화면이에요.')).toBeNull();
  });

  it.each(['/studies/1/season', '/studies/1/season?seq=1'])(
    'S27: 이어가기 질문과 기수 요약 알림의 화면 경로 %s가 열린다 (화면 14, 사람이 정함 2026-12-24)',
    async (path) => {
      installFakeApi({ 'GET /api/me': loggedOut });

      renderRoute(path);

      expect(await screen.findByRole('heading', { name: '기수 요약' })).toBeTruthy();
      expect(screen.queryByText('없는 화면이에요.')).toBeNull();
    },
  );

  it('S16: 없는 경로는 없는 화면이라고 알린다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/no-such-page');

    expect(await screen.findByText('없는 화면이에요.')).toBeTruthy();
  });
});
