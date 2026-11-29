package com.duskafka.studybot.auth.web;

import com.duskafka.studybot.auth.AccountDeletionFollowUpResult;
import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.auth.deletion.AccountDeletionService;
import com.duskafka.studybot.auth.persistence.User;
import com.duskafka.studybot.auth.persistence.UserRepository;
import com.duskafka.studybot.common.error.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 정보 (api.md 4.4 {@code GET /api/me}, 권한: 로그인)와 탈퇴({@code DELETE /api/me}, S15). 로그인하지 않았으면 보안 필터가 401로
 * 답한다.
 */
@RestController
@RequiredArgsConstructor
class MeController {

	/**
	 * 탈퇴한 뒤 지금 요청의 로그인 상태를 정리한다: 세션 무효화(세션 쿠키 {@code Max-Age=0})와 CSRF 토큰 쿠키 지우기. 로그아웃({@code POST
	 * /logout})과 같은 결과다. CSRF 쿠키 저장소는 {@code csrf.spa()}가 쓰는 것과 같은 설정(HttpOnly 끔)이라 같은 이름·경로의 쿠키를 지운다.
	 */
	private static final LogoutHandler SIGN_OUT = new CompositeLogoutHandler(new SecurityContextLogoutHandler(),
			new CsrfLogoutHandler(CookieCsrfTokenRepository.withHttpOnlyFalse()));

	private final UserRepository userRepository;

	private final AccountDeletionService accountDeletionService;

	@GetMapping("/api/me")
	MeResponse me(@AuthenticationPrincipal LoginUser loginUser) {
		User user = this.userRepository.findById(loginUser.userId())
			.orElseThrow(() -> new UnauthorizedException("로그인이 필요해요."));
		return new MeResponse(user.getId(), user.getGithubLogin(), user.getAvatarUrl());
	}

	/**
	 * 계정 삭제 (5.16). 방장인 스터디가 있으면 409 {@code OWNS_STUDY}(그 스터디 ID들 {@code studyIds})로 거절한다. 삭제하면 200과 커밋 뒤
	 * 한 일의 결과를 돌려준다. 예: {@code {"githubApp": {"result": "MANUAL_REMOVAL_NEEDED", "manualRemovalUrl": "..."}}}
	 */
	@DeleteMapping("/api/me")
	Map<String, FollowUpResponse> delete(@AuthenticationPrincipal LoginUser loginUser, Authentication authentication,
			HttpServletRequest request, HttpServletResponse response) {
		List<AccountDeletionFollowUpResult> results = this.accountDeletionService.delete(loginUser.userId());
		SIGN_OUT.logout(request, response, authentication);
		Map<String, FollowUpResponse> body = new LinkedHashMap<>();
		for (AccountDeletionFollowUpResult result : results) {
			body.put(result.target(), new FollowUpResponse(result.result(), result.manualRemovalUrl()));
		}
		return body;
	}

	/**
	 * 커밋 뒤 한 일의 결과.
	 *
	 * @param result 결과 이름 (GitHub App: {@code REMOVED}, {@code NOT_INSTALLED}, {@code MANUAL_REMOVAL_NEEDED})
	 * @param manualRemovalUrl 사용자가 직접 정리할 곳. 직접 할 일이 없으면 {@code null}
	 */
	record FollowUpResponse(String result, @Nullable String manualRemovalUrl) {
	}

}
