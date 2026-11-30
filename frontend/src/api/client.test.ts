import { describe, expect, it } from 'vitest';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { api, ApiError, logout, unwrap } from './client';

describe('API 클라이언트', () => {
  it('S16: 상태를 바꾸는 요청에는 XSRF-TOKEN 쿠키 값을 X-XSRF-TOKEN 헤더로 붙인다 (api.md 4.5 CSRF)', async () => {
    document.cookie = 'XSRF-TOKEN=token-123; path=/';
    const fake = installFakeApi({ 'DELETE /api/studies/3/members/me': () => new Response(null, { status: 204 }) });

    await api.DELETE('/api/studies/{studyId}/members/me', { params: { path: { studyId: 3 } } });

    expect(fake.requests[0]?.headers.get('X-XSRF-TOKEN')).toBe('token-123');
  });

  it('S16: GET 요청에는 CSRF 헤더를 붙이지 않는다', async () => {
    document.cookie = 'XSRF-TOKEN=token-123; path=/';
    const fake = installFakeApi({ 'GET /api/me': { id: 1, githubLogin: 'a', avatarUrl: null } });

    await api.GET('/api/me');

    expect(fake.requests[0]?.headers.get('X-XSRF-TOKEN')).toBeNull();
  });

  it('S16: CSRF 쿠키 값이 깨져 있어도(퍼센트 인코딩 오류) GET 요청은 그대로 나간다', async () => {
    document.cookie = 'XSRF-TOKEN=%; path=/';
    const fake = installFakeApi({ 'GET /api/me': { id: 1, githubLogin: 'a', avatarUrl: null } });

    const result = await api.GET('/api/me');

    expect(result.response.status).toBe(200);
    expect(fake.requests).toHaveLength(1);
  });

  it('S16: 로그아웃은 CSRF 헤더를 붙여 POST /logout을 보낸다', async () => {
    document.cookie = 'XSRF-TOKEN=token-456; path=/';
    const fake = installFakeApi({ 'POST /logout': () => new Response(null, { status: 204 }) });

    await logout();

    expect(fake.requests[0]?.headers.get('X-XSRF-TOKEN')).toBe('token-456');
  });

  it('S16: problem+json 오류에서 status·code·detail을 꺼낸다 (화면은 code로 가른다, api.md 4.4)', async () => {
    installFakeApi({
      'POST /api/studies/3/exemptions': () => problem(409, '이번 기수 면제권을 다 썼어요.', 'EXEMPTION_LIMIT_REACHED'),
    });

    const result = await api.POST('/api/studies/{studyId}/exemptions', {
      params: { path: { studyId: 3 } },
      body: { studyDay: '2026-11-30' },
    });

    const error = captureError(() => unwrap(result));
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 409, code: 'EXEMPTION_LIMIT_REACHED', detail: '이번 기수 면제권을 다 썼어요.' });
  });

  it('S16: 성공 응답은 본문을 그대로 돌려준다', async () => {
    installFakeApi({ 'GET /api/me': () => json({ id: 1, githubLogin: 'a', avatarUrl: null }) });

    expect(unwrap(await api.GET('/api/me'))).toEqual({ id: 1, githubLogin: 'a', avatarUrl: null });
  });
});

function captureError(action: () => unknown): unknown {
  try {
    action();
  } catch (error) {
    return error;
  }
  throw new Error('오류가 나지 않았어요');
}
