import { QueryClient } from '@tanstack/react-query';
import { ApiError } from './api/client';

/**
 * 서버 상태 캐시 (TanStack Query). 4xx는 다시 해도 같으니 다시 시도하지 않고, 네트워크 오류와 5xx만 두 번까지 다시 시도한다.
 * 테스트는 retry: false로 바로 실패를 본다.
 */
export function createQueryClient(options: { retry?: false } = {}): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry:
          options.retry ??
          ((failureCount, error) => !(error instanceof ApiError && error.status < 500) && failureCount < 2),
        staleTime: 30_000,
      },
    },
  });
}
