package com.duskafka.studybot.notification;

/**
 * 디스코드에 보이는 글에서 마크다운을 막는다 (security.md 9.7 '디스코드 게시물', 사람이 정함 2026-11-28). 스터디 이름(사용자가 정함)에 {@code **}·
 * {@code [텍스트](주소)}를 넣어 모양을 바꾸거나 가짜 링크를 만들지 못하게 한다. 채널 게시(S14)와 명령의 답(S30)이 함께 쓴다.
 */
public final class DiscordMarkdown {

	private static final String SPECIAL = "\\*_~`|>[]";

	private DiscordMarkdown() {
	}

	/** 디스코드 마크다운 문자 앞에 {@code \}를 붙여 글자 그대로 보이게 한다. */
	public static String escape(String text) {
		StringBuilder escaped = new StringBuilder(text.length());
		for (char ch : text.toCharArray()) {
			if (SPECIAL.indexOf(ch) >= 0) {
				escaped.append('\\');
			}
			escaped.append(ch);
		}
		return escaped.toString();
	}

}
