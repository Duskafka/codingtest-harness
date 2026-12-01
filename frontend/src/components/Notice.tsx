import { ApiError } from '../api/client';

export function Loading({ label = '불러오는 중…' }: { label?: string }) {
  return (
    <p className="muted" aria-busy="true">
      {label}
    </p>
  );
}

/** 요청 실패 안내. 서버가 준 detail이 있으면 그 문장을, 없으면 일반 안내를 보여 준다. */
export function ErrorNotice({ error, fallback }: { error: unknown; fallback: string }) {
  const message = error instanceof ApiError && error.detail !== undefined ? error.detail : fallback;
  return (
    <p className="notice notice-error" role="alert">
      {message}
    </p>
  );
}
