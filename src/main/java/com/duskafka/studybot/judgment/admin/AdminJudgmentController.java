package com.duskafka.studybot.judgment.admin;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.judgment.DayRejudgment;
import com.duskafka.studybot.judgment.RejudgeSummary;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 도구: 특정 스터디·날짜 다시 판정 (S15 만들 것 5, 5.17). 관리자 판별은 보안 설정이 한다 (결정 제안서 012). 스터디 멤버 여부는 보지
 * 않는다(운영자 도구).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminJudgmentController {

	private final DayRejudgment dayRejudgment;

	/**
	 * 결과가 빈 멤버 일만 판정한다. 200과 판정한 수·건너뛴 수·실패한 수를 돌려준다. 없는 스터디는 404, 판정 배치가 아직 오지 않은 날은 409
	 * {@code DAY_NOT_JUDGED_YET}, 날짜 형식(yyyy-MM-dd)이 틀리면 400이다.
	 */
	@PostMapping("/admin/studies/{studyId}/days/{studyDay}/rejudge")
	RejudgeSummary rejudge(@PathVariable long studyId,
			@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate studyDay,
			@AuthenticationPrincipal LoginUser admin) {
		log.info("관리자가 다시 판정해요: admin={}, study={}, day={}", admin.userId(), studyId, studyDay);
		return this.dayRejudgment.rejudge(studyId, studyDay);
	}

}
