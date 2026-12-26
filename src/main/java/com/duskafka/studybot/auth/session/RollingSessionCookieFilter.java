package com.duskafka.studybot.auth.session;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Collections;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.CookieSerializer.CookieValue;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 로그인한 세션의 요청마다 세션 쿠키를 다시 내려 줘서, 브라우저 쪽 쿠키 만료(Max-Age 30일)도 서버 세션처럼 굴러가게 한다
 * (30일 롤링, api.md 4.5, 결정 제안서 002 ② a).
 *
 * <p>Spring Session은 세션이 새로 생기거나 ID가 바뀔 때만 쿠키를 쓴다. 그래서 Max-Age만 정해 두면 서버 세션은
 * 요청마다 연장되는데 쿠키는 로그인한 날로부터 30일에 끝나, 실제로는 '로그인 뒤 30일 절대 만료'가 된다.
 * 이 필터는 Spring Session의 세션 필터 바로 뒤에서 돌며, 요청에 로그인한 세션이 있으면 같은 값의 쿠키를 다시 쓴다.
 * 쿠키 속성(이름, Secure, HttpOnly, SameSite, Max-Age)은 Spring Session과 같은 {@link CookieSerializer}가 정한다.
 *
 * <p>같은 요청에서 세션 ID가 바뀌거나(다시 로그인) 세션이 무효가 되면(로그아웃) Spring Session이 나중에 쿠키를 한 번 더 쓰고,
 * 브라우저는 마지막 Set-Cookie를 따른다.
 *
 * <p>로그인을 마치기 전의 세션에는 쓰지 않는다. 로그인하기 전에 시작한 요청의 응답이 로그인보다 늦게 오면, 옛 쿠키가 새 세션의 쿠키를 덮어 그
 * 브라우저의 로그인이 풀린다.
 */
public class RollingSessionCookieFilter extends OncePerRequestFilter {

	private final CookieSerializer cookieSerializer;

	public RollingSessionCookieFilter(CookieSerializer cookieSerializer) {
		this.cookieSerializer = cookieSerializer;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		HttpSession session = request.getSession(false);
		if (session != null && isLoggedIn(session)) {
			this.cookieSerializer.writeCookieValue(new CookieValue(request, response, session.getId()));
		}
		filterChain.doFilter(request, response);
	}

	/** 로그인 정보가 있는지만 본다. 값을 꺼내면 로그인이 필요 없는 요청에서도 역직렬화하게 된다. */
	private static boolean isLoggedIn(HttpSession session) {
		return Collections.list(session.getAttributeNames())
			.contains(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
	}

}
