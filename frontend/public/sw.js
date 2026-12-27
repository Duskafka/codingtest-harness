// @ts-check
/// <reference lib="webworker" />
/*
 * studybot 서비스 워커 (S16 만들 것 3, 5.8 '만들 것').
 *
 * 알림 전용이다. 요청을 가로채지 않고(fetch 리스너 없음) 아무것도 캐시하지 않는다. 오프라인 캐시를 욕심내면 '배포했는데 옛 화면이
 * 뜨는' 문제가 생긴다 (frontend.md 7장). 이 파일은 번들하지 않는 고정 주소(/sw.js)라 이름에 해시가 없고, Nginx가 no-cache로 주며
 * 화면은 updateViaCache 'none'으로 등록한다 (src/push/pushDevice.ts).
 *
 * 서버가 보내는 내용은 백엔드 PushMessage {type, title, body, url}이다. url은 같은 출처의 화면 경로(product.md 2.6 '화면 경로')다.
 */

const sw = /** @type {ServiceWorkerGlobalScope} */ (/** @type {unknown} */ (self));

const ICON = '/icons/icon-192.png';

/** @typedef {{ type: string, title: string, body: string, url: string }} PushMessage */

/** payload가 없거나 깨졌을 때 띄우는 알림. userVisibleOnly 구독이라 push를 받으면 늘 알림을 보여야 한다. */
/** @type {PushMessage} */
const FALLBACK = { type: 'UNKNOWN', title: 'studybot', body: '새 알림이 있어요.', url: '/' };

/**
 * @param {PushMessageData | null} data
 * @returns {PushMessage}
 */
function readMessage(data) {
  if (data === null) {
    return FALLBACK;
  }
  /** @type {unknown} */
  let parsed;
  try {
    parsed = data.json();
  } catch {
    return FALLBACK;
  }
  if (typeof parsed !== 'object' || parsed === null) {
    return FALLBACK;
  }
  const message = /** @type {Record<string, unknown>} */ (parsed);
  if (typeof message.title !== 'string' || typeof message.body !== 'string') {
    return FALLBACK;
  }
  return {
    type: typeof message.type === 'string' ? message.type : FALLBACK.type,
    title: message.title,
    body: message.body,
    url: typeof message.url === 'string' ? message.url : FALLBACK.url,
  };
}

/**
 * 누를 때 열 경로. 같은 출처의 경로만 연다. 다른 출처·javascript: 주소처럼 이 앱 화면이 아니면 홈(/)이다.
 * @param {unknown} url
 * @returns {string}
 */
function screenPath(url) {
  if (typeof url !== 'string') {
    return '/';
  }
  try {
    const resolved = new URL(url, sw.location.origin);
    if (resolved.origin !== sw.location.origin) {
      return '/';
    }
    const path = resolved.pathname + resolved.search + resolved.hash;
    // 정리한 경로가 //로 시작하면 여는 쪽에서 다른 출처의 주소로 읽는다. 돌려줄 경로를 한 번 더 풀어 본다.
    return new URL(path, sw.location.origin).origin === sw.location.origin ? path : '/';
  } catch {
    return '/';
  }
}

// 새 워커가 기다리지 않고 바로 넘겨받는다. 캐시가 없어 옛 워커와 섞여도 옛 화면이 남지 않는다.
sw.addEventListener('install', () => {
  void sw.skipWaiting();
});

sw.addEventListener('activate', (event) => {
  event.waitUntil(sw.clients.claim());
});

sw.addEventListener('push', (event) => {
  const message = readMessage(event.data);
  // tag를 두지 않는다. 마감 전 알림의 url은 날마다 같은 /studies/{id}/today라, tag로 묶으면 어제 알림이 남은 기기에서 오늘 알림이
  // 소리·진동 없이 바꿔 끼워진다(renotify는 사파리·파이어폭스에 없음). 5.8 '빠지는 건 안 돼요'. 같은 날 알림을 새것으로 덮는 것은
  // 아직 배달되지 않은 메시지에 대해 서버의 Topic 헤더(종류·스터디·날, 5.8)가 한다.
  event.waitUntil(
    sw.registration.showNotification(message.title, {
      body: message.body,
      icon: ICON,
      data: { url: message.url },
    }),
  );
});

sw.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const data = /** @type {{ url?: unknown } | null | undefined} */ (event.notification.data);
  const path = screenPath(data?.url);
  const target = new URL(path, sw.location.origin).href;
  event.waitUntil(
    sw.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((windows) => {
      const opened = windows.find((client) => client.url === target);
      if (opened !== undefined) {
        return opened.focus();
      }
      return sw.clients.openWindow(path);
    }),
  );
});
