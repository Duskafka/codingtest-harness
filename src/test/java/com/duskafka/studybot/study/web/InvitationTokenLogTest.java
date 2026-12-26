package com.duskafka.studybot.study.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.error.GlobalExceptionHandler;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.study.InvitationOpens;
import com.duskafka.studybot.study.service.InvitationService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 초대 토큰은 가입 권한이라 앱 로그에 남기지 않는다 (S05 후속, infra.md 9.6 "로그에는 비밀을 넣지 않아요").
 * 토큰이 주소 경로에 있어서({@code /api/invitations/{token}}), 요청 주소를 적는 로그가 토큰을 함께 적지 않는지 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class InvitationTokenLogTest {

	private static final String TOKEN = "S05-fake-invitation-token-must-not-be-logged";

	private final InvitationService invitationService = mock(InvitationService.class);

	private final MockMvcTester mvc = MockMvcTester.of(
			List.of(new InvitationController(this.invitationService, mock(InvitationOpens.class),
					mock(RequestRateLimiter.class))),
			builder -> builder.setControllerAdvice(new GlobalExceptionHandler())
				.setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
				.build());

	@AfterEach
	void logOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	@DisplayName("S05 후속: 초대 미리보기에서 예상하지 못한 예외가 나도 앱 로그에 토큰을 남기지 않는다")
	void unexpectedExceptionDoesNotLogToken(CapturedOutput output) {
		given(this.invitationService.preview(any())).willThrow(new IllegalStateException("DB에 연결하지 못함"));

		assertThat(this.mvc.get().uri("/api/invitations/{token}", TOKEN)).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);

		assertThat(output.getAll()).doesNotContain(TOKEN)
			.contains("처리하지 못한 예외", "/api/invitations/{token}", "DB에 연결하지 못함");
	}

	@Test
	@DisplayName("S05 후속: 초대 수락에서 예상하지 못한 예외가 나도 앱 로그에 토큰을 남기지 않는다")
	void unexpectedExceptionOnAcceptDoesNotLogToken(CapturedOutput output) {
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(new LoginUser(1, 2), null));
		given(this.invitationService.accept(any(), anyLong())).willThrow(new IllegalStateException("DB에 연결하지 못함"));

		assertThat(this.mvc.post().uri("/api/invitations/{token}/accept", TOKEN))
			.hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);

		assertThat(output.getAll()).doesNotContain(TOKEN)
			.contains("처리하지 못한 예외", "/api/invitations/{token}/accept", "DB에 연결하지 못함");
	}

}
