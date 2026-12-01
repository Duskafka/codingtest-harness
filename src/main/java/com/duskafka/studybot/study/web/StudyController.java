package com.duskafka.studybot.study.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.study.service.MembershipService;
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

	/** 스터디 만들기 (권한: 로그인). 201과 스터디 상세. */
	@PostMapping
	ResponseEntity<StudyDetailResponse> create(@AuthenticationPrincipal LoginUser loginUser,
			@Valid @RequestBody CreateStudyRequest request) {
		long studyId = this.creationService.create(loginUser.userId(), request.toNewStudy());
		return ResponseEntity.created(URI.create("/api/studies/" + studyId))
			.body(StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId())));
	}

	/** 스터디 상세 (권한: 멤버). */
	@GetMapping("/{studyId}")
	StudyDetailResponse detail(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/** 이름 변경과 방장 위임 (권한: 방장). 바뀐 스터디 상세. */
	@PatchMapping("/{studyId}")
	StudyDetailResponse update(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody UpdateStudyRequest request) {
		this.settingsService.update(studyId, loginUser.userId(), request.name(), request.ownerUserId());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/**
	 * 규칙 변경 (권한: 방장). 다음 스터디 일 항목은 다음 스터디 일부터, 다음 기수 항목은 다음 기수부터 적용한다 (R2, OD-08).
	 * 바뀐 스터디 상세를 돌려준다 (예정된 변경은 {@code upcomingRules}).
	 */
	@PutMapping("/{studyId}/rules")
	StudyDetailResponse changeRules(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@Valid @RequestBody UpdateRulesRequest request) {
		this.ruleService.change(studyId, loginUser.userId(), request.basedOn(), request.toSettings());
		return StudyDetailResponse.from(this.queryService.detail(studyId, loginUser.userId()));
	}

	/** 스터디 탈퇴 (권한: 멤버). 방장은 위임한 뒤에만 (409). */
	@DeleteMapping("/{studyId}/members/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void leave(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		this.membershipService.leave(studyId, loginUser.userId());
	}

}
