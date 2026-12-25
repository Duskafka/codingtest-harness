import { afterEach, describe, expect, it, vi } from 'vitest';
import { MONEY_NOTICE, shareCard, weeklyShareCard } from '../test/fixtures';

/** 모듈이 로드 상태를 기억하므로 테스트마다 새로 불러온다. */
async function freshModule() {
  vi.resetModules();
  return import('./kakao');
}

function sdkScripts(): HTMLScriptElement[] {
  return [...document.querySelectorAll<HTMLScriptElement>('script')].filter((script) =>
    script.src.startsWith('https://t1.kakaocdn.net/'),
  );
}

/** 카카오 SDK가 window.Kakao에 두는 모양의 가짜. */
function fakeSdk(initialized = false) {
  let ready = initialized;
  return {
    init: vi.fn(() => {
      ready = true;
    }),
    isInitialized: vi.fn(() => ready),
    Share: { sendDefault: vi.fn() },
  };
}

afterEach(() => {
  for (const script of sdkScripts()) script.remove();
  delete window.Kakao;
  vi.unstubAllEnvs();
});

describe('카카오 JavaScript SDK 불러오기 (5.9, S16 만들 것 5)', () => {
  it('S16: 고정한 버전의 SDK를 SRI와 crossorigin=anonymous로 한 번만 넣고, 다시 불러도 같은 Promise를 준다', async () => {
    const { loadKakaoSdk } = await freshModule();

    const first = loadKakaoSdk('test-key');
    const second = loadKakaoSdk('test-key');

    expect(second).toBe(first);
    const scripts = sdkScripts();
    expect(scripts).toHaveLength(1);
    const [script] = scripts;
    expect(script?.src).toBe('https://t1.kakaocdn.net/kakao_js_sdk/2.8.5/kakao.min.js');
    expect(script?.integrity).toBe('sha384-v6JKY3z4FUkWq21oZDHZe74YvuPk/WUrVLrDHTBojHXClOSa3iXy7sCXPY1jkFbj');
    expect(script?.crossOrigin).toBe('anonymous');
    window.Kakao = fakeSdk();
    script?.dispatchEvent(new Event('load'));
    await first;
  });

  it('S16: 불러온 뒤 초기화하지 않은 SDK면 키로 한 번 초기화한다', async () => {
    const { loadKakaoSdk } = await freshModule();
    const sdk = fakeSdk();

    const loading = loadKakaoSdk('test-key');
    window.Kakao = sdk;
    sdkScripts()[0]?.dispatchEvent(new Event('load'));

    await expect(loading).resolves.toBe(sdk);
    expect(sdk.init).toHaveBeenCalledTimes(1);
    expect(sdk.init).toHaveBeenCalledWith('test-key');
  });

  it('S16: 이미 초기화한 SDK는 다시 초기화하지 않는다', async () => {
    const { loadKakaoSdk } = await freshModule();
    const sdk = fakeSdk(true);

    const loading = loadKakaoSdk('test-key');
    window.Kakao = sdk;
    sdkScripts()[0]?.dispatchEvent(new Event('load'));

    await expect(loading).resolves.toBe(sdk);
    expect(sdk.init).not.toHaveBeenCalled();
  });

  it('S16: 스크립트를 받지 못하면(차단·오프라인·SRI 불일치) 거절하고, 다음에 부르면 다시 넣는다', async () => {
    const { loadKakaoSdk } = await freshModule();

    const failed = loadKakaoSdk('test-key');
    sdkScripts()[0]?.dispatchEvent(new Event('error'));

    await expect(failed).rejects.toThrow();
    expect(sdkScripts()).toHaveLength(0);
    const again = loadKakaoSdk('test-key');
    expect(again).not.toBe(failed);
    expect(sdkScripts()).toHaveLength(1);
    window.Kakao = fakeSdk();
    sdkScripts()[0]?.dispatchEvent(new Event('load'));
    await again;
  });

  it('S16: 스크립트가 왔는데 window.Kakao가 없으면 거절한다', async () => {
    const { loadKakaoSdk } = await freshModule();

    const loading = loadKakaoSdk('test-key');
    sdkScripts()[0]?.dispatchEvent(new Event('load'));

    await expect(loading).rejects.toThrow();
  });
});

describe('카카오 JavaScript 키 (빌드 환경 변수 VITE_KAKAO_JAVASCRIPT_KEY)', () => {
  it('S16: 키가 없거나 비어 있으면 null이다 (카카오 공유를 숨김)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', '');
    const { kakaoKey } = await freshModule();

    expect(kakaoKey()).toBeNull();
  });

  it('S16: 테스트에서는 키를 따로 넣지 않으면 키가 없다. 개발자의 frontend/.env.local 키를 읽지 않는다 (CodeRabbit 리뷰)', async () => {
    const { kakaoKey } = await freshModule();

    expect(kakaoKey()).toBeNull();
  });

  it('S16: 키가 있으면 앞뒤 공백을 지운 값이다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', ' test-key \n');
    const { kakaoKey } = await freshModule();

    expect(kakaoKey()).toBe('test-key');
  });
});

describe('카카오톡 텍스트 템플릿 (사람이 정함 2026-12-16 "텍스트 템플릿")', () => {
  it('S16: 공유 카드의 제목과 요약 두 줄을 글로, 오늘 현황 주소를 링크와 "현황 보기" 버튼으로 쓴다', async () => {
    const { kakaoTextTemplate } = await freshModule();

    expect(kakaoTextTemplate(shareCard())).toEqual({
      objectType: 'text',
      text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-member) · 마감 24:00',
      link: { webUrl: 'https://example.com/studies/1/today', mobileWebUrl: 'https://example.com/studies/1/today' },
      buttonTitle: '현황 보기',
    });
  });

  it('S16: 글이 카카오 한도 200자를 넘으면 199자에 …를 붙여 200자로 줄인다', async () => {
    const { kakaoTextTemplate } = await freshModule();
    const names = Array.from({ length: 10 }, (_, index) => `member-with-a-very-long-login-${String(index)}`).join(', ');
    const card = shareCard({ summary: `완료 0명 · 남음 12명 (${names} 외 2명) · 마감 24:00` });

    const { text } = kakaoTextTemplate(card);

    expect(Array.from(text)).toHaveLength(200);
    expect(text.endsWith('…')).toBe(true);
    expect(text.startsWith(`${card.title}\n완료 0명 · 남음 12명 (`)).toBe(true);
  });

  it('S16: 줄일 때 이모지 같은 두 단위 글자를 반으로 자르지 않는다 (글자 수는 코드 포인트로 셈)', async () => {
    const { kakaoTextTemplate } = await freshModule();
    const card = shareCard({ title: '🔥'.repeat(150), summary: '🔥'.repeat(100) });

    const { text } = kakaoTextTemplate(card);

    expect(Array.from(text)).toHaveLength(200);
    expect(text).toBe(`${'🔥'.repeat(150)}\n${'🔥'.repeat(48)}…`);
  });

  it('S16: 200자 그대로는 줄이지 않는다', async () => {
    const { kakaoTextTemplate } = await freshModule();
    const card = shareCard({ title: 'a'.repeat(100), summary: 'b'.repeat(99) });

    expect(kakaoTextTemplate(card).text).toBe(`${'a'.repeat(100)}\n${'b'.repeat(99)}`);
  });
});

describe('카카오톡 공유 결과의 콜백 인자 (5.9 \'공유 결과 웹훅\', S29)', () => {
  it('S29: 카드에 토큰이 있으면 콜백 인자로 함께 보낸다. 글, 링크, 버튼은 그대로다', async () => {
    const { kakaoTextTemplate } = await freshModule();

    expect(kakaoTextTemplate(shareCard({ kakaoCallbackToken: 'signed-token' }))).toStrictEqual({
      ...kakaoTextTemplate(shareCard()),
      serverCallbackArgs: { token: 'signed-token' },
    });
  });

  it('S29: 카드에 토큰이 없으면(키가 없는 서버, 주간 카드) 콜백 인자를 보내지 않는다', async () => {
    const { kakaoTextTemplate } = await freshModule();

    expect(kakaoTextTemplate(shareCard())).not.toHaveProperty('serverCallbackArgs');
    expect(kakaoTextTemplate(weeklyShareCard())).not.toHaveProperty('serverCallbackArgs');
  });
});

describe('주간 정산과 벌금 금액이 있는 카드 (S21)', () => {
  it('S21: 안내 문구가 있으면 셋째 줄로 넣고, 주간 카드는 "정산 보기" 버튼이다', async () => {
    const { kakaoTextTemplate } = await freshModule();
    const card = weeklyShareCard();

    expect(kakaoTextTemplate(card)).toEqual({
      objectType: 'text',
      text: `${card.title}\n${card.summary}\n${MONEY_NOTICE}`,
      link: { webUrl: card.url, mobileWebUrl: card.url },
      buttonTitle: '정산 보기',
    });
    expect(kakaoTextTemplate(shareCard({ notice: MONEY_NOTICE })).buttonTitle).toBe('현황 보기');
  });

  it('S21: 200자를 넘으면 이름 쪽을 줄이고 안내 문구는 남긴다', async () => {
    const { kakaoTextTemplate } = await freshModule();
    const names = Array.from({ length: 10 }, (_, i) => `member-with-a-long-login-${String(i)}`);
    const card = weeklyShareCard({ summary: `낼 돈 있음 12명 (${names.join(', ')} 외 2명)` });

    const { text } = kakaoTextTemplate(card);

    expect(Array.from(text).length).toBeLessThanOrEqual(200);
    expect(text).toBe(`${card.title}\n낼 돈 있음 12명 (${names.slice(0, 4).join(', ')}…\n${MONEY_NOTICE}`);
  });

  it('S21: 금액이 든 카드를 줄일 때 금액 가운데서 자르지 않는다. "12,0…"처럼 틀린 금액으로 읽히지 않는다', async () => {
    const { kakaoTextTemplate } = await freshModule();
    for (let length = 1; length <= 39; length += 1) {
      const people = Array.from({ length: 10 }, (_, i) => `${'m'.repeat(length)}${String(i)} 12,000원`);
      const card = weeklyShareCard({ summary: `낼 돈 120,000원 (${people.join(', ')}) · 돌려받을 돈 45,000원 (jieun 45,000원)` });

      const { text } = kakaoTextTemplate(card);

      expect(Array.from(text).length).toBeLessThanOrEqual(200);
      const body = text.slice(0, -`\n${MONEY_NOTICE}`.length);
      expect(body).toMatch(/원\)?…?$/);
    }
  });
});
