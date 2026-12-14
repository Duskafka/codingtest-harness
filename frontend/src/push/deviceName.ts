/**
 * 구독 목록 한 줄의 기기 이름. 서버는 등록할 때의 User-Agent를 기기 구분 표시용으로 512자까지 남긴다 (api.md 4.4).
 * 긴 문자열 그대로는 알아보기 어려워 브라우저·기기만 짧게 뽑는다. 모르는 모양이면 '알 수 없는 브라우저' 같은 말로 둔다.
 */
export function deviceName(userAgent: string | null | undefined): string {
  if (userAgent === null || userAgent === undefined || userAgent.trim() === '') {
    return '알 수 없는 기기';
  }
  return `${browserOf(userAgent)} · ${systemOf(userAgent)}`;
}

function browserOf(ua: string): string {
  // 순서가 중요하다. Edge·삼성 인터넷은 Chrome을, Chrome은 Safari를 함께 적는다
  if (/EdgA?\/|EdgiOS\//.test(ua)) return 'Edge';
  if (ua.includes('SamsungBrowser/')) return '삼성 인터넷';
  if (/Firefox\/|FxiOS\//.test(ua)) return 'Firefox';
  if (ua.includes('OPR/')) return 'Opera';
  if (/Chrome\/|CriOS\//.test(ua)) return 'Chrome';
  if (ua.includes('Safari/')) return 'Safari';
  return '알 수 없는 브라우저';
}

function systemOf(ua: string): string {
  if (/iPhone|iPod/.test(ua)) return 'iPhone';
  if (ua.includes('iPad')) return 'iPad';
  if (ua.includes('Android')) return 'Android';
  if (ua.includes('Windows')) return 'Windows';
  if (ua.includes('CrOS')) return 'ChromeOS';
  if (/Macintosh|Mac OS X/.test(ua)) return 'Mac';
  if (ua.includes('Linux')) return 'Linux';
  return '알 수 없는 기기';
}
