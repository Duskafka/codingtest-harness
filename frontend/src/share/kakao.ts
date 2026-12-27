import type { Schemas } from '../api/client';

/**
 * 카카오톡 공유 (5.9, S16 만들 것 5). 방장이 오늘 현황이나 주간 정산(S21)의 버튼을 누르면 JavaScript SDK의 `Kakao.Share.sendDefault`로
 * 공유 카드를 보낸다. 대상(단톡방)은 사람이 고르고, 자동 발송은 하지 않는다 (D18).
 *
 * SDK는 버전과 SRI 값을 고정해 쓴다 (https://developers.kakao.com/docs/latest/ko/javascript/download, 2.8.5는 2026-11-11 배포).
 * 버전을 올릴 때는 그 페이지의 'SRI 해시'로 INTEGRITY도 함께 바꾼다. 받은 파일이 값과 다르면 브라우저가 실행하지 않는다.
 * 스크립트 주소의 폴더(`/kakao_js_sdk/`)는 CSP `script-src`에 있다 (deploy/web/nginx/security-headers.conf).
 */
export const KAKAO_SDK_SRC = 'https://t1.kakaocdn.net/kakao_js_sdk/2.8.5/kakao.min.js';
const KAKAO_SDK_INTEGRITY = 'sha384-v6JKY3z4FUkWq21oZDHZe74YvuPk/WUrVLrDHTBojHXClOSa3iXy7sCXPY1jkFbj';

/** 텍스트 템플릿의 `text` 한도 (https://developers.kakao.com/docs/latest/ko/message-template/default '텍스트', 최대 200자). */
const KAKAO_TEXT_MAX = 200;

/** 기본 템플릿 중 텍스트 템플릿 (사람이 정함 2026-12-16 "텍스트 템플릿"). */
export interface KakaoTextTemplate {
  objectType: 'text';
  text: string;
  link: { webUrl: string; mobileWebUrl: string };
  buttonTitle: string;
  /**
   * 공유가 전송되면 카카오가 공유 결과 웹훅의 본문에 그대로 담아 서버로 보내는 값 (5.9 '공유 결과 웹훅', S29).
   * 이름 `token`은 서버가 읽는 이름(KakaoShareWebhookController)과 같아야 한다.
   */
  serverCallbackArgs?: { token: string };
}

/** 이 앱이 쓰는 SDK의 부분 (https://developers.kakao.com/sdk/reference/js/release/Kakao.html). */
export interface KakaoSdk {
  init(key: string): void;
  isInitialized(): boolean;
  Share: { sendDefault(settings: KakaoTextTemplate): void };
}

declare global {
  interface Window {
    Kakao?: KakaoSdk;
  }
}

/**
 * 카카오 JavaScript 키. 빌드 때 넣는 공개 값이고 등록한 도메인에서만 동작한다 (frontend.md 7장, 5.9).
 * 운영 이미지는 저장소 변수 `KAKAO_JAVASCRIPT_KEY`를 빌드 인자로 받는다 (사람이 정함 2026-12-16 "저장소 변수", H-06).
 * 없으면 null이고, 화면은 카카오톡 버튼을 숨기고 '공유 문구 복사'만 보인다.
 */
export function kakaoKey(): string | null {
  const key = import.meta.env.VITE_KAKAO_JAVASCRIPT_KEY?.trim() ?? '';
  return key === '' ? null : key;
}

let loading: Promise<KakaoSdk> | null = null;

/**
 * SDK 스크립트를 한 번만 넣고, 불러오면 키로 초기화한다. 받지 못하면(차단·오프라인·SRI 불일치) 거절하고 넣은 스크립트를 지워,
 * 다음에 부르면 다시 넣는다. 첫 방문에 모든 화면이 받지 않게 공유 버튼을 그리는 화면만 부른다.
 */
export function loadKakaoSdk(key: string): Promise<KakaoSdk> {
  loading ??= new Promise<KakaoSdk>((resolve, reject) => {
    const script = document.createElement('script');
    script.src = KAKAO_SDK_SRC;
    script.integrity = KAKAO_SDK_INTEGRITY;
    script.crossOrigin = 'anonymous';
    script.async = true;
    const fail = (reason: string) => {
      script.remove();
      loading = null;
      reject(new Error(reason));
    };
    script.addEventListener('load', () => {
      const sdk = window.Kakao;
      if (sdk === undefined) {
        fail('카카오 SDK가 없어요.');
        return;
      }
      try {
        if (!sdk.isInitialized()) {
          sdk.init(key);
        }
      } catch {
        fail('카카오 SDK를 초기화하지 못했어요.');
        return;
      }
      resolve(sdk);
    });
    script.addEventListener('error', () => {
      fail('카카오 SDK를 받지 못했어요.');
    });
    document.head.append(script);
  });
  return loading;
}

/**
 * 공유 카드(api.md 4.4 '공유 카드')를 텍스트 템플릿으로 바꾼다. 글은 5.9 '카드 예시'의 제목과 요약이고,
 * 돈을 말하는 카드면 안내(`notice`)를 한 줄 더 넣는다 (S21). 마지막 줄의 주소는 링크와 '현황 보기'·'정산 보기' 버튼이 된다.
 * 이름이 길어 200자를 넘으면 요약의 끝을 '…'로 줄이고 안내는 남긴다. 돈을 말하는 카드는 이름이나 금액 가운데가 아니라 그 앞에서 줄인다.
 * 글자 수는 코드 포인트로 세어 이모지를 반으로 자르지 않는다.
 * 카드에 토큰이 있으면 콜백 인자로 함께 보낸다. 키가 없는 서버의 카드와 주간 카드에는 토큰이 없다 (S29).
 */
export function kakaoTextTemplate(card: Schemas['ShareCardResponse']): KakaoTextTemplate {
  const notice = card.notice == null ? '' : `\n${card.notice}`;
  const max = KAKAO_TEXT_MAX - Array.from(notice).length;
  const chars = Array.from(`${card.title}\n${card.summary}`);
  const body = chars.length > max ? `${cut(chars.slice(0, max - 1).join(''), card)}…` : chars.join('');
  return {
    objectType: 'text',
    text: body + notice,
    link: { webUrl: card.url, mobileWebUrl: card.url },
    buttonTitle: card.type === 'weekly' ? '정산 보기' : '현황 보기',
    ...(card.kakaoCallbackToken == null ? {} : { serverCallbackArgs: { token: card.kakaoCallbackToken } }),
  };
}

/** 돈을 말하는 카드면 끊긴 마지막 항목을 버린다. "12,000원"이 "12,0…"이 되면 틀린 금액으로 읽힌다. */
function cut(text: string, { title, notice }: Schemas['ShareCardResponse']): string {
  const end = Math.max(text.lastIndexOf(', '), text.lastIndexOf(' · '));
  return notice != null && end > title.length ? text.slice(0, end) : text;
}
