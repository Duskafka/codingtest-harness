import createClient, { type Middleware } from 'openapi-fetch';
import type { components, paths } from './schema';

export type Schemas = components['schemas'];

/** Spring Security {@code csrf.spa()}가 내려 주는 쿠키와 돌려받는 헤더 (api.md 4.5, OD-01). */
export const CSRF_COOKIE = 'XSRF-TOKEN';
export const CSRF_HEADER = 'X-XSRF-TOKEN';

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS', 'TRACE']);

export function readCookie(name: string): string | undefined {
  for (const pair of document.cookie.split(';')) {
    const [key, ...value] = pair.trim().split('=');
    if (key === name) {
      const raw = value.join('=');
      try {
        return decodeURIComponent(raw);
      } catch {
        // 퍼센트 인코딩이 깨진 값. 고치지 않고 그대로 보내 서버가 거절(403)하게 한다
        return raw;
      }
    }
  }
  return undefined;
}

/** 상태를 바꾸는 요청에 CSRF 토큰을 붙인다. 쿠키는 서버가 첫 GET 응답에서 내려 준다. 안전한 메서드는 쿠키를 읽지 않는다. */
function addCsrfToken(headers: Headers, method: string): void {
  if (SAFE_METHODS.has(method.toUpperCase())) {
    return;
  }
  const token = readCookie(CSRF_COOKIE);
  if (token !== undefined) {
    headers.set(CSRF_HEADER, token);
  }
}

const csrf: Middleware = {
  onRequest({ request }) {
    addCsrfToken(request.headers, request.method);
    return request;
  },
};

/**
 * 타입이 붙은 API 클라이언트. 타입은 백엔드 명세(frontend/openapi.json)에서 만든다 (S16 만들 것 1).
 * 같은 출처라 세션 쿠키가 함께 간다. fetch는 부를 때마다 찾는다(테스트가 바꿔 끼울 수 있게).
 */
export const api = createClient<paths>({
  baseUrl: window.location.origin,
  fetch: (request) => globalThis.fetch(request),
});
api.use(csrf);

/** 서버 오류 (application/problem+json, api.md 4.4). 화면은 {@link code}로 가르고, {@link detail}은 보여 주기만 한다. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;
  readonly detail: string | undefined;

  constructor(status: number, code: string | undefined, detail: string | undefined) {
    super(detail ?? `요청이 실패했어요 (HTTP ${String(status)})`);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.detail = detail;
  }

  static from(response: Response, body: unknown): ApiError {
    const problem = typeof body === 'object' && body !== null ? (body as Record<string, unknown>) : {};
    const code = typeof problem.code === 'string' ? problem.code : undefined;
    const detail = typeof problem.detail === 'string' ? problem.detail : undefined;
    return new ApiError(response.status, code, detail);
  }
}

/** openapi-fetch 결과에서 본문을 꺼낸다. 실패면 {@link ApiError}를 던진다 (TanStack Query가 오류로 다루게). */
export function unwrap<D>(result: { data?: D; error?: unknown; response: Response }): D {
  if (!result.response.ok) {
    throw ApiError.from(result.response, result.error);
  }
  return result.data as D;
}

/** 로그아웃 (POST /logout, 204). 로그아웃 필터가 처리해 명세에 없어 직접 보낸다 (SecurityConfiguration). */
export async function logout(): Promise<void> {
  const headers = new Headers();
  addCsrfToken(headers, 'POST');
  const response = await globalThis.fetch(new URL('/logout', window.location.origin), {
    method: 'POST',
    headers,
    credentials: 'same-origin',
  });
  if (!response.ok) {
    throw ApiError.from(response, undefined);
  }
}

/** GitHub 로그인을 시작하는 주소 (api.md 4.5). 성공하면 서버가 홈(/)으로, 실패하면 /?login_error로 보낸다. */
export const LOGIN_URL = '/oauth2/authorization/github';
