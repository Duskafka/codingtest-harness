package com.duskafka.studybot.auth.session;

import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.stereotype.Component;

/**
 * 세션을 두는 기간 (S04 후속).
 *
 * <p>스펙의 30일 롤링({@code spring.session.timeout})을 '로그인 세션'의 기간으로 읽었다(security.md 9.8). 로그인을 시작할 때도 세션이 하나
 * 생기는데(콜백까지 state와 PKCE 값을 기억한다), 로그인을 마치지 않은 세션까지 DB에 30일 둘 까닭이 없다. 그래서 새 세션은 짧게 두고, 로그인에
 * 성공하면 30일로 늘린다. 로그인하기 전의 기간은 스펙에 없어서 PR 판단 기록과 스펙 변경 제안에 적었다.
 *
 * <p>Spring Boot도 같은 저장소에 {@code spring.session.timeout}을 기본 기간으로 넣는데, 그 설정이 가장 먼저 적용되고 이 설정이 뒤에
 * 적용된다 ({@code JdbcSessionAutoConfiguration}).
 */
@Component
public class SessionLifetime implements SessionRepositoryCustomizer<JdbcIndexedSessionRepository> {

	/**
	 * 로그인을 마치기 전의 세션을 두는 기간. GitHub에서 가입이나 2단계 인증을 하고 돌아올 시간이다. 이보다 늦게 돌아오면 로그인 오류 안내가
	 * 나오고, 다시 누르면 된다.
	 */
	static final Duration BEFORE_LOGIN = Duration.ofMinutes(30);

	private final Duration afterLogin;

	SessionLifetime(@Value("${spring.session.timeout}") Duration sessionTimeout) {
		this.afterLogin = sessionTimeout;
	}

	@Override
	public void customize(JdbcIndexedSessionRepository sessionRepository) {
		sessionRepository.setDefaultMaxInactiveInterval(BEFORE_LOGIN);
	}

	/** 로그인에 성공한 세션을 30일 롤링으로 바꾼다. */
	public void extendForLogin(HttpSession session) {
		session.setMaxInactiveInterval(Math.toIntExact(this.afterLogin.toSeconds()));
	}

}
