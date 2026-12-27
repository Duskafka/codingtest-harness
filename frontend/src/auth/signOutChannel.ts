/**
 * 한 탭의 로그아웃을 같은 브라우저의 다른 탭에 알린다 (S16 후속, 사람이 정함 2026-12-27). 세션은 탭들이 함께 써서, 다른 탭은 서버에 다시
 * 묻기 전까지 앞사람의 화면을 그대로 보여 준다. 없는 브라우저에서는 알리지 못하고, 그 탭으로 돌아올 때 다시 묻는 것(useMe)으로 바뀐다.
 */
const CHANNEL = 'studybot.sign-out';

function open(): BroadcastChannel | null {
  return typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel(CHANNEL);
}

export function announceSignOut(): void {
  const channel = open();
  channel?.postMessage(null);
  channel?.close();
}

/** 로그아웃 알림을 듣는다. 알린 탭 자신에게도 온다. 돌려준 함수를 부르면 그만 듣는다. */
export function onSignOut(listener: () => void): () => void {
  const channel = open();
  if (channel !== null) {
    channel.onmessage = listener;
  }
  return () => channel?.close();
}
