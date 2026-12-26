package com.duskafka.studybot.auth.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

/**
 * 로그인을 시작하는 주소를 {@code /oauth2/authorization/github} 하나로 정하고, 그 주소의 쿼리는 읽지 않는다 (S04 후속, api.md 4.5).
 *
 * <p>Spring Security의 기본 해석기는 {@code /oauth2/authorization/} 뒤의 이름이 무엇이든 받는다. 등록하지 않은 제공자나 해석할 수 없는 쿼리면 예외를
 * 던지는데, 로그인 필터가 그것을 500으로 답하고 스택까지 로그에 남긴다. 잘못된 주소는 서버 오류가 아니므로 다른 주소는 넘겨서 없는
 * 주소(404)가 되게 한다. state와 PKCE를 붙이는 일은 기본 해석기가 그대로 한다.
 */
@Component
public class GithubLoginRequestResolver implements OAuth2AuthorizationRequestResolver {

	private static final RequestMatcher LOGIN_START = PathPatternRequestMatcher
		.pathPattern(DefaultOAuth2AuthorizationRequestResolver.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI + "/github");

	private final OAuth2AuthorizationRequestResolver delegate;

	public GithubLoginRequestResolver(ClientRegistrationRepository clientRegistrationRepository) {
		this.delegate = new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository);
	}

	@Override
	public @Nullable OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
		return LOGIN_START.matches(request) ? this.delegate.resolve(new WithoutParameters(request)) : null;
	}

	@Override
	public @Nullable OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
		return this.delegate.resolve(new WithoutParameters(request), clientRegistrationId);
	}

	/** 기본 해석기는 쿼리의 {@code action}을 읽어 콜백 주소의 일부로 쓴다. 우리 콜백 주소는 하나라 읽을 것이 없다. */
	private static final class WithoutParameters extends HttpServletRequestWrapper {

		private WithoutParameters(HttpServletRequest request) {
			super(request);
		}

		@Override
		public @Nullable String getParameter(String name) {
			return null;
		}

	}

}
