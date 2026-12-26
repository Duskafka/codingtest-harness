import type { EnableFailure } from './usePushDevice';

/** 알림 받기가 실패했을 때의 안내. 막힘(denied)은 기기 상태가 따로 보여 주니 여기서는 다루지 않는다. */
const FAILURE_TEXT: Record<Exclude<EnableFailure, 'denied'>, string> = {
  dismissed: '알림 허용을 고르지 않았어요. 받으려면 다시 눌러 주세요.',
  'push-service': '이 브라우저의 푸시 서비스에 등록하지 못했어요. 잠시 뒤 다시 눌러 주세요.',
  rejected: '이 브라우저의 푸시 서비스는 등록할 수 없어요. Chrome·Edge·Firefox·Safari 같은 다른 브라우저로 열어 주세요.',
  'too-many-devices': '알림을 받는 기기는 20대까지 등록할 수 있어요. 알림 설정에서 쓰지 않는 기기를 해제한 뒤 다시 눌러 주세요.',
  'too-often': '짧은 시간에 너무 여러 번 눌렀어요. 1분쯤 뒤에 다시 눌러 주세요.',
  server: '이 기기를 등록하지 못했어요. 잠시 뒤 다시 눌러 주세요.',
};

export function EnableFailureNotice({ failure }: { failure: EnableFailure | null }) {
  if (failure === null || failure === 'denied') {
    return null;
  }
  return (
    <p className="notice notice-error" role="alert">
      {FAILURE_TEXT[failure]}
    </p>
  );
}

/** 알림이 막힌 브라우저. 한 번 막히면 화면이 다시 물을 수 없어 브라우저 설정에서 풀어야 한다 (5.8). */
export const DENIED_TEXT =
  '이 브라우저에서 studybot 알림이 막혀 있어요. 브라우저 설정의 사이트 권한에서 알림을 허용한 뒤 이 화면을 다시 열어 주세요.';

/** iPhone·iPad는 iOS 16.4 이상에서 홈 화면에 추가한 앱으로만 웹 푸시를 받는다 ([S30], 5.8 iPhone, 2.7). */
export function IosHomeScreenSteps() {
  return (
    <ol className="ios-steps">
      <li>사파리 아래쪽(iPad는 위쪽)의 공유 버튼을 눌러요.</li>
      <li>&apos;홈 화면에 추가&apos;를 눌러요.</li>
      <li>홈 화면에 생긴 studybot을 열고 로그인해요.</li>
      <li>머리글의 &apos;알림 설정&apos;에서 &apos;알림 허용&apos;을 눌러요.</li>
    </ol>
  );
}
