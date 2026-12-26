package com.duskafka.studybot.study.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.validation.PageLimits;
import com.duskafka.studybot.study.MemberStudies;
import com.duskafka.studybot.study.MemberStudies.GraceStudy;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이어가기에서 그만해 막 탈퇴한 스터디 중 마지막 날의 유예가 남은 곳 (S27, R14 '이어가기에서 그만한 멤버'). 권한: 로그인, 내 것만.
 *
 * <p>탈퇴하면 내 스터디 목록({@code GET /api/studies})에서 바로 빠지는데, 마지막 날의 수동 인증은 유예가 끝날 때까지 낼 수 있다. '내 풀이' 화면이 그
 * 스터디를 고르게 하려고 준다 (사람이 정함 2026-12-24 S27 세션 "'내 풀이'에서 고르게"). 평소에는 비어 있다.
 */
@RestController
@RequiredArgsConstructor
class GraceStudyController {

	/** 목록 한 페이지의 최대 크기 ({@code GET /api/studies}와 같음). 목록 API는 전부 페이지네이션한다 (api.md 4.4). */
	static final int MAX_PAGE_SIZE = 50;

	private final MemberStudies memberStudies;

	/** 유예가 남은 스터디, 스터디 ID 순서. */
	@GetMapping("/api/me/grace-studies")
	PagedModel<GraceStudyResponse> list(@AuthenticationPrincipal LoginUser loginUser,
			@RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
		return new PagedModel<>(
				this.memberStudies.graceStudiesOf(loginUser.userId(), page, size).map(GraceStudyResponse::from));
	}

	/**
	 * 유예가 남은 스터디 하나.
	 *
	 * @param id 스터디 ID
	 * @param name 스터디 이름
	 * @param timezone 스터디 시간대 ID. 화면이 유예 시각을 마지막 날 00:00부터 센 시각(24:30)으로 보여 준다 (product.md 2.6 마감 표기)
	 * @param studyDay 마지막 날. 이날의 수동 인증만 낼 수 있다
	 * @param graceEndsAt 이 시각 전까지 낼 수 있다
	 */
	record GraceStudyResponse(long id, String name, String timezone, LocalDate studyDay, Instant graceEndsAt) {

		static GraceStudyResponse from(GraceStudy study) {
			return new GraceStudyResponse(study.studyId(), study.name(), study.timezone(), study.studyDay(),
					study.graceEndsAt());
		}

	}

}
