package com.duskafka.studybot.study.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.study.MemberStudies;
import com.duskafka.studybot.study.MemberStudies.GraceStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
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

	private final MemberStudies memberStudies;

	@GetMapping("/api/me/grace-studies")
	GraceStudiesResponse list(@AuthenticationPrincipal LoginUser loginUser) {
		return new GraceStudiesResponse(
				this.memberStudies.graceStudiesOf(loginUser.userId()).stream().map(GraceStudyResponse::from).toList());
	}

	/** @param studies 유예가 남은 스터디. 없으면 빈 배열 */
	record GraceStudiesResponse(List<GraceStudyResponse> studies) {
	}

	/**
	 * 유예가 남은 스터디 하나.
	 *
	 * @param id 스터디 ID
	 * @param name 스터디 이름
	 * @param studyDay 마지막 날. 이날의 수동 인증만 낼 수 있다
	 * @param graceEndsAt 이 시각 전까지 낼 수 있다
	 */
	record GraceStudyResponse(long id, String name, LocalDate studyDay, Instant graceEndsAt) {

		static GraceStudyResponse from(GraceStudy study) {
			return new GraceStudyResponse(study.studyId(), study.name(), study.studyDay(), study.graceEndsAt());
		}

	}

}
