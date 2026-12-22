/** 증거 링크의 모양. 서버 검증과 같다 (수동 인증, 이의): http·https만, 공백 없이 (9.7). */
export const HTTP_LINK = /^https?:\/\/\S+$/i;

/** 증거 링크의 최대 길이. 서버 검증과 같다. */
export const LINK_MAX = 2000;

export const LINK_ERROR = '증거 링크는 http:// 또는 https://로 시작해야 해요.';
