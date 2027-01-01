package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.ratelimit.RateLimitedRequest;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.common.validation.PageLimits;
import com.duskafka.studybot.ledger.service.LedgerEntryService;
import com.duskafka.studybot.ledger.service.LedgerEntryService.Recorded;
import com.duskafka.studybot.ledger.service.LedgerQueryService;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 원장 API (api.md 4.4, S20 만들 것 4·5). 권한: 멤버(조회), 방장(기록). 권한 검사는 서비스가 한다.
 */
@RestController
@RequestMapping("/api/studies/{studyId}/ledger")
@RequiredArgsConstructor
class LedgerController {

	/** 목록 한 페이지의 최대 크기. 다른 목록과 같다 (api.md 4.4). */
	static final int MAX_PAGE_SIZE = 50;

	/**
	 * 요청 헤더 {@code Idempotency-Key}의 모양. 8-4-4-4-12자리를 다 적은 UUID만 받는다. {@code UUID} 타입으로 바로 받으면
	 * {@code 1-1-1-1-1}처럼 줄여 쓴 값도 통과한다.
	 */
	private static final String UUID_PATTERN = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";

	private final LedgerQueryService ledgerQueryService;

	private final LedgerEntryService ledgerEntryService;

	private final RequestRateLimiter rateLimiter;

	/**
	 * 원장 조회: 기수, 멤버마다의 잔액, 원장 줄 한 페이지. 잔액은 페이지와 상관없이 모든 줄의 합이다.
	 *
	 * @param userId 이 사람의 잔액과 줄만. 없으면 모두. 이 스터디의 멤버였던 적이 없으면 404
	 */
	@GetMapping
	LedgerResponse view(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam(required = false) @Nullable Long userId, @RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
		return LedgerResponse.from(this.ledgerQueryService.view(studyId, loginUser.userId(), userId, page, size));
	}

	/**
	 * 납부·보증금·환급 기록 (방장). 201과 새 줄. 같은 {@code Idempotency-Key}로 같은 내용을 다시 보내면 줄을 더 넣지 않고 200과 처음 줄을
	 * 돌려준다. 거절은 409의 {@code code}로 구분한다: {@code IDEMPOTENCY_KEY_REUSED}, {@code SEASON_NOT_STARTED},
	 * {@code PENALTY_TYPE_MISMATCH}. 너무 자주 보내면 429.
	 */
	@PostMapping("/entries")
	@ApiResponse(responseCode = "201", description = "새로 기록함")
	@ApiResponse(responseCode = "200", description = "같은 Idempotency-Key로 이미 기록함 (처음 줄)")
	ResponseEntity<LedgerEntryResponse> record(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestHeader("Idempotency-Key") @Pattern(regexp = UUID_PATTERN) String idempotencyKey,
			@Valid @RequestBody LedgerEntryRequest request) {
		this.rateLimiter.check(RateLimitedRequest.LEDGER_ENTRY, loginUser.userId());
		Recorded recorded = this.ledgerEntryService.record(studyId, loginUser.userId(), UUID.fromString(idempotencyKey),
				request.toNewEntry());
		return ResponseEntity.status(recorded.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.body(LedgerEntryResponse.from(recorded.line()));
	}

}
