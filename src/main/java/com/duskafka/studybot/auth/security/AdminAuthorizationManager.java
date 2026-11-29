package com.duskafka.studybot.auth.security;

import com.duskafka.studybot.auth.LoginUser;
import java.util.Set;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

/**
 * {@code /admin/**}의 관리자 판별 (S15 만들 것 5, api.md 4.5 '앱에서도 역할 확인', 결정 제안서 012). 로그인한 사용자의 GitHub 숫자 ID가
 * 허용 목록({@code studybot.admin.github-ids})에 있으면 관리자다.
 *
 * <p>요청마다 지금 설정과 비교한다. 로그인할 때 역할을 세션(30일 롤링)에 넣지 않으므로, 목록에서 빼고 재시작하면 바로 회수된다. 로그인하지
 * 않았으면 거절하고, 보안 필터가 401로 답한다(익명 사용자의 거절은 인증 진입점으로 감). 로그인했지만 목록에 없으면 403이다.
 */
@Slf4j
@Component
@EnableConfigurationProperties(AdminProperties.class)
public class AdminAuthorizationManager implements AuthorizationManager<RequestAuthorizationContext> {

	private static final AuthorizationDecision GRANTED = new AuthorizationDecision(true);

	private static final AuthorizationDecision DENIED = new AuthorizationDecision(false);

	private final Set<Long> adminGithubIds;

	AdminAuthorizationManager(AdminProperties properties) {
		this.adminGithubIds = properties.githubIdSet();
		log.info("관리자 GitHub ID 허용 목록: {}개", this.adminGithubIds.size());
	}

	@Override
	public AuthorizationResult authorize(Supplier<? extends @Nullable Authentication> authentication,
			RequestAuthorizationContext context) {
		Authentication current = authentication.get();
		if (current == null || !current.isAuthenticated() || !(current.getPrincipal() instanceof LoginUser user)) {
			return DENIED;
		}
		return this.adminGithubIds.contains(user.githubId()) ? GRANTED : DENIED;
	}

}
