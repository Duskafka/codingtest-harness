import { vi } from 'vitest';

type Handler = (request: Request) => Response | Promise<Response>;

/** 가짜 응답 하나: 응답을 만드는 함수, 또는 JSON으로 줄 본문. 응답 본문은 한 번만 읽을 수 있어 요청마다 새로 만든다. */
type Route = Handler | Record<string, unknown>;

function isHandler(route: Route): route is Handler {
  return typeof route === 'function';
}

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

/** 서버의 오류 응답 모양 (api.md 4.4: application/problem+json, 화면이 가를 때는 code). */
export function problem(status: number, detail: string, code?: string): Response {
  const body = { type: 'about:blank', title: 'Error', status, detail, ...(code === undefined ? {} : { code }) };
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/problem+json' } });
}

/**
 * fetch를 가짜 API로 바꾼다. 경로는 "메서드 경로"(쿼리 제외)로 찾는다. 없는 경로는 404다.
 * 받은 요청은 requests에 쌓인다.
 */
export function installFakeApi(routes: Record<string, Route>) {
  const requests: Request[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const request = input instanceof Request ? input : new Request(input, init);
      requests.push(request.clone());
      const key = `${request.method} ${new URL(request.url).pathname}`;
      const route = routes[key];
      if (route === undefined) {
        return problem(404, `테스트에 없는 요청: ${key}`);
      }
      return isHandler(route) ? await route(request) : json(route);
    }),
  );
  return { requests };
}

export const loggedOut = () => problem(401, '로그인이 필요해요.');
