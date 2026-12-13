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

/** 스터디 상세·설정에서 상세를 다시 받지 못했을 때. */
export const STALE_DETAIL = '스터디 정보를 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.';

/**
 * 받아 둔 내용이 있는데 다시 받기가 실패했다. 옛 내용이 지금처럼 보이지 않게 알리고 다시 받을 길을 준다.
 * 오늘 현황·스터디 상세·설정이 함께 쓴다 (CodeRabbit 리뷰).
 */
export function StaleNotice({ text, onRetry, retrying = false }: { text: string; onRetry: () => void; retrying?: boolean }) {
  return (
    <div className="notice notice-error stack" role="alert">
      <p>{text}</p>
      <div className="actions">
        <button type="button" className="button button-quiet" onClick={onRetry} disabled={retrying}>
          다시 불러오기
        </button>
      </div>
    </div>
  );
}
