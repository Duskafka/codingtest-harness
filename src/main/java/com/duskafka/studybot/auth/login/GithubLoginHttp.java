package com.duskafka.studybot.auth.login;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

/**
 * 로그인 콜백이 GitHub에 보내는 두 요청(토큰 교환, {@code GET /user})의 HTTP 설정.
 *
 * <p>Spring Security의 기본값에는 시간 제한이 없어서, GitHub가 답하지 않으면 콜백 요청이 끝나지 않고 스레드를 붙잡는다. 또 리다이렉트를 따라가서
 * 정해 둔 GitHub 주소가 아닌 곳에 요청할 수 있다. 그래서 GitHub API 클라이언트({@code GithubApiClient})와 같은 시간 제한을 걸고 리다이렉트를
 * 따라가지 않는다. 2xx가 아닌 답은 모두 실패로 본다. 실패는 {@code OAuth2AuthenticationException}이 되어 로그인 실패 화면으로 간다.
 *
 * <p>본문 변환기는 Spring Security 7.1의 기본값과 같다. 오류 처리기는 2xx가 아닌 답을 모두 오류로 보게 바꾼다. 기본값은 4xx·5xx만 오류로 봐서,
 * 따라가지 않은 리다이렉트의 본문을 정상 응답으로 읽을 수 있다.
 */
public final class GithubLoginHttp {

	static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	/** 요청을 보내고 본문을 다 받을 때까지의 제한. */
	static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

	private GithubLoginHttp() {
	}

	/** code를 토큰으로 바꾸는 클라이언트. */
	public static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> accessTokenResponseClient() {
		RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
		client.setRestClient(RestClient.builder()
			.requestFactory(requestFactory())
			.configureMessageConverters(converters -> converters.addCustomConverter(new FormHttpMessageConverter())
				.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
			.defaultStatusHandler(new TokenErrorHandler())
			.build());
		return client;
	}

	/** {@code GET /user}를 부르는 서비스. */
	static OAuth2UserService<OAuth2UserRequest, OAuth2User> userInfoService() {
		RestTemplate rest = new RestTemplate(requestFactory());
		rest.setErrorHandler(new UserInfoErrorHandler());
		DefaultOAuth2UserService service = new DefaultOAuth2UserService();
		service.setRestOperations(rest);
		return service;
	}

	private static ClientHttpRequestFactory requestFactory() {
		HttpClient http = HttpClient.newBuilder()
			.connectTimeout(CONNECT_TIMEOUT)
			.followRedirects(HttpClient.Redirect.NEVER)
			.proxy(ProxySelector.getDefault())
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(http);
		requestFactory.setReadTimeout(READ_TIMEOUT);
		return requestFactory;
	}

	/** 토큰 교환의 오류. 400의 본문은 OAuth 오류({@code error})로 읽는다 (Spring Security 기본값). */
	private static final class TokenErrorHandler extends OAuth2ErrorResponseErrorHandler {

		@Override
		public boolean hasError(ClientHttpResponse response) throws IOException {
			return !response.getStatusCode().is2xxSuccessful();
		}

	}

	/**
	 * {@code GET /user}의 오류. GitHub REST API의 오류 본문은 OAuth 오류 모양이 아니라서 읽지 않는다. 기본값은 400의 본문을 OAuth 오류로
	 * 읽다가 실패하면 로그인 실패가 아닌 예외를 던져 500이 된다.
	 */
	private static final class UserInfoErrorHandler extends DefaultResponseErrorHandler {

		@Override
		public boolean hasError(ClientHttpResponse response) throws IOException {
			return !response.getStatusCode().is2xxSuccessful();
		}

	}

}
