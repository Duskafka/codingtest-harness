package com.duskafka.studybot.appeal.web;

import com.duskafka.studybot.appeal.persistence.AppealStatus;
import com.duskafka.studybot.appeal.service.AppealDecisionService;
import com.duskafka.studybot.appeal.service.AppealFilingService;
import com.duskafka.studybot.appeal.service.AppealQueryService;
import com.duskafka.studybot.appeal.web.AppealResponses.AppealDetailResponse;
import com.duskafka.studybot.appeal.web.AppealResponses.AppealFilingPeriodResponse;
import com.duskafka.studybot.appeal.web.AppealResponses.AppealResponse;
import com.duskafka.studybot.appeal.web.DecideAppealRequest.Decision;
import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.ratelimit.RateLimitedRequest;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.common.validation.FourDigitYear;
import com.duskafka.studybot.common.validation.PageLimits;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이의 API (api.md 4.4·4.5, S22). 권한: 멤버(신청, 조회), 방장(결정). 권한 검사는 서비스가 한다.
 */
@RestController
@RequestMapping("/api/studies/{studyId}/appeals")
@RequiredArgsConstructor
class AppealController {

	/** 목록 한 페이지의 최대 크기. 다른 목록과 같다 (api.md 4.4). */
	static final int MAX_PAGE_SIZE = 50;

	private final AppealFilingService filingService;

	private final AppealDecisionService decisionService;

	private final AppealQueryService queryService;

	private final RequestRateLimiter rateLimiter;

	/**
	 * 이의 신청. 201과 새 이의. 내 수동 인증에 반대하면 403이다. 거절은 409의 {@code code}로 구분한다: {@code SOLO_STUDY_NO_APPEALS},
	 * {@code APPEAL_DAY_NOT_JUDGED}, {@code APPEAL_PERIOD_ENDED}, {@code APPEAL_DAY_NOT_FAILED},
	 * {@code SELF_REPORT_NOT_ACCEPTED}, {@code APPEAL_ALREADY_OPEN}. 너무 자주 보내면 429 (S25).
	 */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	AppealResponse file(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody FileAppealRequest request) {
		this.rateLimiter.check(RateLimitedRequest.APPEAL, loginUser.userId());
		return AppealResponse.from(this.filingService.file(studyId, loginUser.userId(), request.toNewAppeal()));
	}

	/**
	 * 이의함. 열린 이의가 먼저, 그 안에서 최근 신청부터. 방장은 모두, 다른 멤버는 자기가 신청했거나 대상인 이의와 방장 본인 건을 본다.
	 *
	 * @param status 이 상태만. 없으면 모두
	 */
	@GetMapping
	PagedModel<AppealResponse> list(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam(required = false) @Nullable AppealStatus status,
			@RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
		return new PagedModel<>(
				this.queryService.list(studyId, loginUser.userId(), status, page, size).map(AppealResponse::from));
	}

	/** 그날 내 판정의 정정을 신청할 수 있는 기한. 화면이 신청 길과 기한을 보여 줄 때 쓴다. */
	@GetMapping("/filing-period")
	AppealFilingPeriodResponse filingPeriod(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @FourDigitYear LocalDate studyDay) {
		return new AppealFilingPeriodResponse(
				this.filingService.judgmentFileBy(studyId, loginUser.userId(), studyDay).orElse(null));
	}

	/** 이의 상세. 볼 수 없는 이의는 404다. */
	@GetMapping("/{appealId}")
	AppealDetailResponse detail(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@PathVariable long appealId) {
		return AppealDetailResponse.from(this.queryService.detail(studyId, loginUser.userId(), appealId));
	}

	/**
	 * 이의 결정 (방장). 200과 닫힌 이의. 거절은 409의 {@code code}로 구분한다: {@code APPEAL_CLOSED}(이미 끝났거나 7일이 지남),
	 * {@code APPEAL_DAY_CHANGED}(결정하는 사이 그날이 바뀜, 다시 시도).
	 */
	@PostMapping("/{appealId}/decision")
	AppealResponse decide(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@PathVariable long appealId, @Valid @RequestBody DecideAppealRequest request) {
		return AppealResponse.from(this.decisionService.decide(studyId, loginUser.userId(), appealId,
				request.decision() == Decision.ACCEPTED));
	}

}
