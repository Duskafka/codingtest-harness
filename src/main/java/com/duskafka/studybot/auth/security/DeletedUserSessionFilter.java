package com.duskafka.studybot.auth.security;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.auth.persistence.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 탈퇴 확인 (S15 후속, CodeRabbit PR #39 리뷰 1, 사람이 정함 2026-11-29 "요청마다 탈퇴 확인").
 *
 * <p>계정 삭제는 그 사용자의 세션을 모두 지운다 (결정 제안서 011). 그런데 로그인과 삭제가 거의 동시에 일어나면, 삭제가 세션을 지운 뒤에
 * 로그인 요청이 예전 사용자 ID로 세션을 저장할 수 있다. 그런 세션이 남아도 쓰지 못하게, 로그인한 요청마다 사용자가 탈퇴했는지 기본키로 한
 * 번 읽는다. 탈퇴했거나 없는 사용자면 그 세션을 무효화하고(세션 행·쿠키 삭제) 인증을 비운 채 로그인하지 않은 요청으로 계속 진행한다. 그래서
 * 보호된 경로는 401이고, 공개 경로(초대 미리보기, health)는 그대로 열린다.
 *
 * <p>빈으로 등록하지 않는다. 등록하면 Spring Boot가 보안 필터 밖의 서블릿 필터로도 건다. {@link SecurityConfiguration}이 앱 체인에 직접
 * 넣는다(인증을 읽은 뒤, 익명 인증과 인가 전).
 */
@Slf4j
class DeletedUserSessionFilter extends OncePerRequestFilter {

	private final UserRepository userRepository;

	private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

	DeletedUserSessionFilter(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = this.contextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof LoginUser user
				&& !this.userRepository.existsActiveById(user.userId())) {
			log.info("탈퇴한 사용자의 세션이라 로그아웃시켜요: user={}", user.userId());
			HttpSession session = request.getSession(false);
			if (session != null) {
				session.invalidate();
			}
			this.contextHolder.clearContext();
		}
		chain.doFilter(request, response);
	}

}
