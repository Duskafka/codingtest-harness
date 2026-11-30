import { screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { installFakeApi, loggedOut } from '../test/fakeApi';
import { renderRoute } from '../test/render';

describe('랜딩 (화면 1)', () => {
  it('S16: 로그인 전 랜딩에 받는 정보(GitHub ID·이름·프로필 사진)와 개인정보처리방침 링크가 보인다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/');

    expect(await screen.findByText(/GitHub ID·이름·프로필 사진/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '개인정보처리방침' }).getAttribute('href')).toBe('/privacy');
  });

  it('S16: GitHub 로그인 버튼은 서버의 로그인 시작 주소로 간다 (api.md 4.5)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/');

    const login = await screen.findByRole('link', { name: 'GitHub로 로그인' });
    expect(login.getAttribute('href')).toBe('/oauth2/authorization/github');
  });

  it('S16: 한 줄 소개가 보인다 (product.md 한 줄 정의)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/');

    expect(await screen.findByText('풀기만 하면 인증·알림·정산은 봇이 하는 코딩테스트 스터디 서비스')).toBeTruthy();
  });

  it('S16: 로그인에 실패하고 돌아오면(?login_error) 다시 시도하라고 알린다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/?login_error');

    expect((await screen.findByRole('alert')).textContent).toContain('로그인하지 못했어요');
  });

  it('S16: 로그인 실패가 없으면 실패 안내를 보여 주지 않는다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/');

    await screen.findByRole('link', { name: 'GitHub로 로그인' });
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S16: 개인정보처리방침 자리 화면이 열리고, 받는 정보를 보여 준다 (본문은 H-08)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/privacy');

    expect(await screen.findByRole('heading', { name: '개인정보처리방침' })).toBeTruthy();
    expect(screen.getByText(/GitHub ID·이름·프로필 사진/)).toBeTruthy();
  });
});
