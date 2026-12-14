import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { EnableFailureNotice } from './PushNotices';
import { usePushDevice } from './usePushDevice';

const HEADING_ID = 'push-opt-in-heading';

/**
 * 가입 직후 알림 권한 요청 칸 (S16 만들 것 4, 5.8 '권한 요청은 첫 방문이 아니라 스터디에 가입한 직후처럼 이유가 분명할 때').
 * 가입 완료 화면(화면 4)과 스터디를 만든 직후 화면(화면 3)에 둔다 (사람이 정함 2026-12-14 "가입 완료·만든 직후에 버튼 칸").
 * 권한은 버튼을 눌렀을 때만 묻는다. 이미 받고 있거나 웹 푸시가 없는 브라우저면 칸을 숨긴다.
 */
export function PushOptIn({ userId }: { userId: number }) {
  const device = usePushDevice(userId);
  // 이 화면에서 등록했고 지금도 받는 중일 때만 성공 안내. 다른 탭에서 해제해 구독이 없어지면 아래 버튼으로 돌아간다 (CodeRabbit #94)
  if (device.started && device.state === 'subscribed') {
    return (
      <Region>
        <p className="notice notice-good" role="status">
          이 기기로 알림을 받아요. <Link to="/notifications">알림 설정</Link>에서 테스트 알림을 띄워 볼 수 있어요.
        </p>
      </Region>
    );
  }
  switch (device.state) {
    case 'default':
    case 'ready':
      return (
        <Region>
          <p className="muted">아직 못 푼 날, 마감 전에 이 기기로 한 번 알려 드려요.</p>
          <EnableFailureNotice failure={device.failure} />
          <div className="actions">
            <button type="button" className="button button-primary" onClick={device.start} disabled={!device.canStart}>
              {device.starting ? '등록하는 중…' : '알림 받기'}
            </button>
          </div>
          {device.keyFailed ? (
            <p className="hint">
              알림 설정을 불러오지 못했어요. <Link to="/notifications">알림 설정</Link>에서 다시 시도할 수 있어요.
            </p>
          ) : null}
        </Region>
      );
    case 'ios-browser':
      return (
        <Region>
          <p className="muted">iPhone·iPad는 홈 화면에 추가한 studybot에서 알림을 받아요 (iOS 16.4 이상).</p>
          <p>
            <Link to="/notifications">받는 방법 보기</Link>
          </p>
        </Region>
      );
    case 'denied':
      return (
        <Region>
          <p className="muted">
            이 브라우저에서 알림이 막혀 있어요. 받으려면 <Link to="/notifications">알림 설정</Link>을 봐 주세요.
          </p>
        </Region>
      );
    case 'subscribed':
    case 'checking':
    case 'unsupported':
    case 'ios-update':
      return null;
  }
}

function Region({ children }: { children: ReactNode }) {
  return (
    <section className="settings-section push-opt-in" aria-labelledby={HEADING_ID}>
      <h2 id={HEADING_ID}>마감 전에 알려 드릴까요?</h2>
      {children}
    </section>
  );
}
