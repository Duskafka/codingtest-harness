package com.duskafka.studybot.discord.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.ratelimit.RateLimitedRequest;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.discord.link.DiscordLinkService;
import com.duskafka.studybot.discord.link.DiscordLinkService.IssuedCode;
import com.duskafka.studybot.discord.link.DiscordLinkService.LinkStatus;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 디스코드 계정 연결 (S30 만들 것 3·6, 화면 10 '디스코드 명령'). 권한은 로그인이고 내 것만 다룬다. 4.4에 없는 경로라 PR 스펙 변경 제안이다. 디스코드
 * 사용자 ID는 화면에 쓸 일이 없어 응답에 담지 않는다 (9.8).
 */
@RestController
@RequestMapping("/api/me/discord-link")
@RequiredArgsConstructor
class DiscordLinkController {

	private final DiscordLinkService service;

	private final RequestRateLimiter rateLimiter;

	/** 연결 상태. 디스코드 명령을 쓰지 않는 서버에서도 200이다. */
	@GetMapping
	DiscordLinkResponse status(@AuthenticationPrincipal LoginUser loginUser) {
		LinkStatus status = this.service.statusOf(loginUser.userId());
		return new DiscordLinkResponse(status.available(), status.linkedAt());
	}

	/** 새 연결 코드. 앞에 받은 코드는 쓸 수 없게 된다. 1분에 20번까지다. */
	@PostMapping("/code")
	@ResponseStatus(HttpStatus.CREATED)
	DiscordLinkCodeResponse issueCode(@AuthenticationPrincipal LoginUser loginUser) {
		this.rateLimiter.check(RateLimitedRequest.DISCORD_LINK_CODE, loginUser.userId());
		IssuedCode code = this.service.issueCode(loginUser.userId());
		return new DiscordLinkCodeResponse(code.code(), code.expiresAt());
	}

	/** 연결 해제. 아직 쓰지 않은 코드도 못 쓰게 된다. 이은 적이 없어도 204다. */
	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unlink(@AuthenticationPrincipal LoginUser loginUser) {
		this.service.unlink(loginUser.userId());
	}

	/**
	 * 연결 상태.
	 *
	 * @param available 디스코드 명령을 쓰는 서버인지. 거짓이면 화면은 연결을 권하지 않는다
	 * @param linkedAt 디스코드 계정을 이은 시각. 잇지 않았으면 {@code null}
	 */
	record DiscordLinkResponse(boolean available, @Nullable Instant linkedAt) {
	}

	/**
	 * 디스코드의 {@code /연결}에 넣을 코드. 서버도 원문을 저장하지 않아 다시 볼 수 없다.
	 *
	 * @param code 코드 ({@code ABCD-2345})
	 * @param expiresAt 만료 시각
	 */
	record DiscordLinkCodeResponse(String code, Instant expiresAt) {
	}

}
