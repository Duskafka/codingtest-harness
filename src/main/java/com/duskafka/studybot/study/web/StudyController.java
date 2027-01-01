package com.duskafka.studybot.study.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.ratelimit.RateLimitedRequest;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.study.service.MembershipService;
import com.duskafka.studybot.study.service.SeasonContinuationService;
import com.duskafka.studybot.study.service.StudyClosingService;
import com.duskafka.studybot.study.service.StudyCreationService;
import com.duskafka.studybot.study.service.StudyQueryService;
import com.duskafka.studybot.study.service.StudyRuleService;
import com.duskafka.studybot.study.service.StudySettingsService;
import com.duskafka.studybot.study.web.StudyResponses.StudyDetailResponse;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 스터디 API (api.md 4.4, S05 만들 것 1·2·3·4·7). 권한 검사는 서비스가 {@code StudyAccess}로 한다.
 */
@RestController
@RequestMapping("/api/studies")
@RequiredArgsConstructor
class StudyController {

	private final StudyCreationService creationService;

	private final StudyQueryService queryService;

	private final StudySettingsService settingsService;

	private final MembershipService membershipService;

	private final StudyRuleService ruleService;

	private final StudyClosingService closingService;

	private final SeasonContinuationService continuationService;

	private final RequestRateLimiter rateLimiter;

	/** 스터디 만들기 (권한: 로그인). 201과 스터디 상세. 너무 자주 보내면 429. */
	@PostMapping
	ResponseEntity<StudyDetailResponse> create(@AuthenticationPrincipal LoginUser loginUser,
			@Valid @RequestBody CreateStudyRequest request) {
		this.rateLimiter.check(RateLimitedRequest.STUDY_CREATE, loginUser.userId());
		long studyId = this.creationService.create(loginUser.userId(), request.toNewStudy());
		return ResponseEntity.created(URI.create("/api/studies/" + studyId))
			.body(StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId())));
	}

	/** 스터디 상세 (권한: 멤버). */
	@GetMapping("/{studyId}")
	StudyDetailResponse detail(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/** 이름 변경과 방장 위임 (권한: 방장). 바뀐 스터디 상세. 너무 자주 보내면 429. */
	@PatchMapping("/{studyId}")
	StudyDetailResponse update(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody UpdateStudyRequest request) {
		this.rateLimiter.check(RateLimitedRequest.STUDY_UPDATE, loginUser.userId());
		this.settingsService.update(studyId, loginUser.userId(), request.name(), request.ownerUserId());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/**
	 * 규칙 변경 (권한: 방장). 다음 스터디 일 항목은 다음 스터디 일부터, 다음 기수 항목은 다음 기수부터 적용한다 (R2, OD-08).
	 * 바뀐 스터디 상세를 돌려준다 (예정된 변경은 {@code upcomingRules}). 너무 자주 보내면 429.
	 */
	@PutMapping("/{studyId}/rules")
	StudyDetailResponse changeRules(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody UpdateRulesRequest request) {
		this.rateLimiter.check(RateLimitedRequest.RULE_CHANGE, loginUser.userId());
		this.ruleService.change(studyId, loginUser.userId(), request.basedOn(), request.toSettings());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/** 스터디 탈퇴 (권한: 멤버). 방장은 위임한 뒤에만 (409). */
	@DeleteMapping("/{studyId}/members/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void leave(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		this.membershipService.leave(studyId, loginUser.userId());
	}

	/** 멤버 내보내기 (권한: 방장, S23). 탈퇴와 같은 처리이고, 내보낸 사람은 다시 가입할 수 없다 (R14). 방장 자신은 409. */
	@DeleteMapping("/{studyId}/members/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removeMember(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@PathVariable long userId) {
		this.membershipService.remove(studyId, loginUser.userId(), userId);
	}

	/**
	 * 스터디 닫기 예약 (권한: 방장, S23). 오늘(지금 시각이 속한 스터디 일)까지 평소대로 하고, 오늘을 판정한 뒤 닫힌다 (R14). 다시 불러도 닫히는 날은
	 * 그대로다. 바뀐 스터디 상세를 돌려준다 ({@code closingDay}).
	 */
	@PostMapping("/{studyId}/closing")
	StudyDetailResponse scheduleClosing(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		this.closingService.schedule(studyId, loginUser.userId());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/** 스터디 닫기 예약 취소 (권한: 방장, S23). 닫히는 날이 끝나기 전에만 된다. 예약하지 않았으면 그대로다. 스터디 상세를 돌려준다. */
	@DeleteMapping("/{studyId}/closing")
	StudyDetailResponse cancelClosing(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		this.closingService.cancel(studyId, loginUser.userId());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/**
	 * 다음 기수를 이어갈지 답한다 (권한: 멤버, S27). 기수가 끝나기 7일 전부터 마지막 날이 끝날 때까지 몇 번이든 바꿀 수 있고, 답하지 않으면 이어간다 (R13).
	 * 그만하면 마지막 날까지 하고 탈퇴한다 (R14). 방장에게는 묻지 않는다 (409). 바뀐 스터디 상세를 돌려준다 ({@code continuation}).
	 */
	@PostMapping("/{studyId}/seasons/next/confirm")
	StudyDetailResponse confirmNextSeason(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody ConfirmNextSeasonRequest request) {
		this.continuationService.answer(studyId, loginUser.userId(), request.seasonSeq(), request.answer());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

}
