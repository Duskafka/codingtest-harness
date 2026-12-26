package com.duskafka.studybot.auth.session;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * 세션 쿠키에서 우리가 만든 모양의 세션 ID만 읽는다 (S04 후속, security.md 9.7).
 *
 * <p>쿠키 값은 브라우저가 보내는 글자라 무엇이든 올 수 있다. Spring Session의 기본 동작은 그 값을 그대로 DB에서 찾는데, PostgreSQL이 받지
 * 않는 글자(NUL)가 있으면 조회가 예외로 끝나 모든 경로가 500이 된다. 세션 ID가 아닌 값은 어차피 맞는 세션이 없으니 세션이 없는 요청으로 본다.
 */
class SessionIdCookieSerializer extends DefaultCookieSerializer {

	/** Spring Session이 만드는 세션 ID는 UUID다 ({@code UuidSessionIdGenerator}). */
	private static final Pattern SESSION_ID = Pattern
		.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	@Override
	public List<String> readCookieValues(HttpServletRequest request) {
		return super.readCookieValues(request).stream().filter(value -> SESSION_ID.matcher(value).matches()).toList();
	}

}
