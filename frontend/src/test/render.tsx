import { QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { createQueryClient } from '../queryClient';
import { routes } from '../routes';

/**
 * 앱의 화면 경로 하나를 연다. 테스트마다 새 쿼리 캐시를 쓰고, 기본은 실패한 요청을 다시 시도하지 않는다.
 * 운영 재시도 설정으로 볼 때는 createQueryClient()를 넘긴다.
 */
export function renderRoute(path: string, queryClient = createQueryClient({ retry: false })) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const view = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return { ...view, router, queryClient };
}
