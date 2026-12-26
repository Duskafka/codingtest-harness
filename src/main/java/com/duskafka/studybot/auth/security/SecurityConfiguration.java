package com.duskafka.studybot.auth.security;

import com.duskafka.studybot.auth.login.GithubLoginHttp;
import com.duskafka.studybot.auth.login.GithubLoginRequestResolver;
import com.duskafka.studybot.auth.login.GithubOAuth2UserService;
import com.duskafka.studybot.auth.login.NoStoreAuthorizedClientRepository;
import com.duskafka.studybot.auth.persistence.UserRepository;
import com.duskafka.studybot.auth.session.SessionLifetime;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionFixationProtectionStrategy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * 경로별 보안 (S04 만들 것 2·4·6·7, api.md 4.5, security.md 9.7).
 *
 * <ul>
 * <li>{@code /webhooks/**}: CSRF와 세션에서 뺀다. 인증은 서명으로만 한다 (서명 검증은 S06).</li>
 * <li>{@code /api/**}: 로그인이 필요하다. 로그인하지 않으면 401, CSRF 토큰이 없거나 틀리면 403
 * ({@code application/problem+json}). 공개 API는 그 단계에서 여기에 하나씩 연다: 초대 미리보기 {@code GET /api/invitations/{token}}
 * (S05).</li>
 * <li>{@code /github/setup}(S07): GitHub App 설치 뒤 브라우저가 돌아오는 화면 경로라 로그인이 필요하다. 메서드와 관계없이
 * 막는다(Spring MVC는 {@code @GetMapping}을 HEAD에도 연결한다). 로그인하지 않았으면 401 JSON 대신 로그인 화면(프론트 홈)으로
 * 보낸다.</li>
 * <li>{@code /admin/**}(S15): 관리자만이다. 로그인하지 않았으면 401, 허용 목록에 없는 사용자는 403이다 ({@link AdminAuthorizationManager},
 * 결정 제안서 012). CSRF 토큰은 다른 상태 변경 요청처럼 필요하다.</li>
 * <li>로그인한 요청마다 사용자가 탈퇴했는지 본다(S15 후속, {@link DeletedUserSessionFilter}). 탈퇴했으면 세션을 무효화하고 로그인하지
 * 않은 요청으로 이어 간다.</li>
 * <li>그 밖의 경로는 연다. 그 경로들은 이렇다: {@code /oauth2/*}·{@code /login/*}은 아래 로그인 필터가 처리하고,
 * {@code POST /logout}은 로그아웃 필터가 처리하며(CSRF 토큰 필요), 외부에 노출하는 Actuator는 health뿐이다.</li>
 * </ul>
 *
 * GitHub 로그인은 GitHub App의 사용자 인증이다 (결정 제안서 005). 인가 요청에는 PKCE가 붙는다 (Spring Security 7의
 * 기본값 {@code requireProofKey=true}). CSRF는 SPA용 공식 설정({@code csrf.spa()})이다.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

	/** 로그인에 성공하면 보내는 곳. 프론트의 홈이다 (api.md 4.5 그림 "302 홈"). */
	static final String LOGIN_SUCCESS_URL = "/";

	/** 로그인에 실패하면 보내는 곳. 프론트가 이 쿼리를 보고 실패를 알린다. */
	static final String LOGIN_FAILURE_URL = "/?login_error";

	/** 로그인 없이 볼 수 있는 API: 초대 미리보기 {@code GET /api/invitations/{token}} (S05). */
	static final String PUBLIC_INVITATION_PREVIEW = "/api/invitations/*";

	/** 로그인 없이 볼 수 있는 API: 웹 푸시 VAPID 공개키 {@code GET /api/push/vapid-public-key} (S13). */
	static final String PUBLIC_VAPID_KEY = "/api/push/vapid-public-key";

	/** 관리자 도구 (S15). 앞단은 Cloudflare Access가 막고(S17 이후), 앱은 GitHub ID 허용 목록으로 확인한다 (결정 제안서 012). */
	static final String ADMIN_PATHS = "/admin/**";

	/** GitHub App Setup URL (S07). 로그인이 필요한 화면 경로다. */
	static final String GITHUB_SETUP = "/github/setup";

	@Bean
	@Order(1)
	SecurityFilterChain webhookSecurityFilterChain(HttpSecurity http) {
		http.securityMatcher("/webhooks/**")
			.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
			.csrf(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.requestCache(AbstractHttpConfigurer::disable);
		return http.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain appSecurityFilterChain(HttpSecurity http, GithubLoginRequestResolver loginRequestResolver,
			GithubOAuth2UserService githubOAuth2UserService,
			NoStoreAuthorizedClientRepository authorizedClientRepository,
			ProblemDetailAuthenticationEntryPoint authenticationEntryPoint,
			ProblemDetailAccessDeniedHandler accessDeniedHandler, AdminAuthorizationManager adminAuthorizationManager,
			SessionLifetime sessionLifetime, UserRepository userRepository) {
		// 요청마다 탈퇴 확인 (S15 후속). 세션에서 인증을 읽은 뒤, 익명 인증·인가 전에 둔다. 탈퇴한 사용자면 로그인하지 않은 요청으로 이어진다.
		http.addFilterBefore(new DeletedUserSessionFilter(userRepository), AnonymousAuthenticationFilter.class);
		http.authorizeHttpRequests(authorize -> authorize
			// 관리자 도구 (S15, 결정 제안서 012). 맨 앞에 두어 아래 규칙보다 먼저 본다. 없는 관리자 경로도 일반 사용자에게는 403이다.
			.requestMatchers(ADMIN_PATHS)
			.access(adminAuthorizationManager)
			// 초대 미리보기는 공개다 (api.md 4.4, S05). 경로 한 칸만 열어서 수락(/accept, 로그인)은 아래 규칙을 따른다.
			.requestMatchers(HttpMethod.GET, PUBLIC_INVITATION_PREVIEW)
			.permitAll()
			// 웹 푸시 VAPID 공개키는 공개다 (api.md 4.4, S13). 서비스 워커가 구독하기 전에 읽는다.
			.requestMatchers(HttpMethod.GET, PUBLIC_VAPID_KEY)
			.permitAll()
			.requestMatchers("/api/**")
			.authenticated()
			.requestMatchers(GITHUB_SETUP)
			.authenticated()
			.requestMatchers("/actuator/health")
			.permitAll()
			.anyRequest()
			.permitAll())
			.oauth2Login(login -> login
				// 로그인 화면은 프론트의 홈이다. 이 값을 정하면 Spring이 만드는 기본 로그인 페이지(/login)가 꺼진다.
				.loginPage(LOGIN_SUCCESS_URL)
				.authorizationEndpoint(authorization -> authorization.authorizationRequestResolver(loginRequestResolver))
				.authorizedClientRepository(authorizedClientRepository)
				.tokenEndpoint(token -> token.accessTokenResponseClient(GithubLoginHttp.accessTokenResponseClient()))
				.userInfoEndpoint(userInfo -> userInfo.userService(githubOAuth2UserService))
				// 기본값은 로그인 결과에 요청 정보(접속 IP, 로그인 전 세션 ID)를 붙여 세션과 함께 DB에 저장한다.
				// 세션은 30일 롤링이라 접속 기록이 끝없이 남을 수 있어서 붙이지 않는다 (security.md 9.8).
				.authenticationDetailsSource(request -> null)
				.successHandler(toHome(sessionLifetime))
				// 기본 처리기는 예외를 세션과 함께 DB에 저장하는데, 그 예외에는 GitHub App의 client secret이 든 로그인 설정이 함께 들어 있다.
				// client secret은 app.env에만 두므로(infra.md 9.6) 저장하지 않고 보내기만 한다.
				.failureHandler((request, response, exception) -> response.sendRedirect(LOGIN_FAILURE_URL)))
			// 로그인하면 세션 ID를 바꾸는 기본값(세션 고정 방지)은 그대로 둔다. 로그인하지 않았거나 다른 사람이면 그보다 먼저 세션 행을 새로 만든다. 세션 ID가
			// 먼저 바뀌면 옛 행이 지워지지 않는다.
			.sessionManagement(session -> session.addSessionAuthenticationStrategy(newSessionUnlessSameUser()))
			.csrf(csrf -> csrf.spa())
			.logout(logout -> logout.logoutUrl("/logout")
				.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
			.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint(authenticationEntryPoint))
				.accessDeniedHandler(accessDeniedHandler))
			// SPA라 로그인 전 요청을 저장했다가 되돌려 보내지 않는다. 로그인하면 늘 홈으로 간다.
			.requestCache(AbstractHttpConfigurer::disable);
		return http.build();
	}

	/**
	 * 로그인하지 않은 브라우저나 다른 사람의 세션이면, 로그인할 때 빈 세션 행을 새로 만든다.
	 *
	 * <p>요청은 저마다 세션을 읽어 두었다가 끝날 때 세션 ID까지 다시 저장한다. 그래서 같은 행을 쓰면, 로그인과 겹친 요청이 늦게 끝날 때 로그인하기 전의
	 * 세션 ID나 앞사람의 세션 ID가 되살아난다. 로그인하지 않았던 브라우저는 로그인도 풀린다. 다른 사람으로 로그인할 때는 새 행을 쓰면 겹친 요청 때문에
	 * 한 번 더 로그인해야 할 수 있지만, 앞사람의 세션을 끊는 쪽을 골랐다.
	 *
	 * <p>같은 사람이 다시 로그인하면 행을 그대로 둔다. 새로 만들면 겹친 요청이 세션에 넣은 값(GitHub App 설치의 state)이 사라지고, 늦게 끝난 요청이
	 * 내려 준 옛 쿠키로는 들어갈 수 없게 된다. 이때는 세션 ID가 되살아나도 그 사람이 이미 로그인해 있던 세션이다.
	 */
	private static SessionAuthenticationStrategy newSessionUnlessSameUser() {
		SessionFixationProtectionStrategy newSession = new SessionFixationProtectionStrategy();
		newSession.setMigrateSessionAttributes(false);
		return (authentication, request, response) -> {
			Authentication current = SecurityContextHolder.getContext().getAuthentication();
			if (current == null || !current.getName().equals(authentication.getName())) {
				newSession.onAuthentication(authentication, request, response);
			}
		};
	}

	/** 로그인에 성공하면 로그인하기 전의 짧은 세션을 30일로 늘리고({@link SessionLifetime}) 늘 홈으로 보낸다. */
	private static AuthenticationSuccessHandler toHome(SessionLifetime sessionLifetime) {
		SimpleUrlAuthenticationSuccessHandler toHome = new SimpleUrlAuthenticationSuccessHandler(LOGIN_SUCCESS_URL);
		toHome.setAlwaysUseDefaultTargetUrl(true);
		return (request, response, authentication) -> {
			sessionLifetime.extendForLogin(request.getSession());
			toHome.onAuthenticationSuccess(request, response, authentication);
		};
	}

	/**
	 * 로그인하지 않은 요청에 답하는 방법. API는 401 problem+json이고, 브라우저가 화면으로 오는 {@code /github/setup}만
	 * 로그인 화면(프론트 홈)으로 보낸다(HEAD도 GET과 같게). 로그인하면 늘 홈으로 가므로 원래 주소를 기억하지 않는다.
	 */
	private static AuthenticationEntryPoint entryPoint(ProblemDetailAuthenticationEntryPoint problemEntryPoint) {
		AuthenticationEntryPoint toLoginPage = (request, response, ex) -> response.sendRedirect(LOGIN_SUCCESS_URL);
		return DelegatingAuthenticationEntryPoint.builder()
			.addEntryPointFor(toLoginPage, PathPatternRequestMatcher.pathPattern(GITHUB_SETUP))
			.defaultEntryPoint(problemEntryPoint)
			.build();
	}

}
