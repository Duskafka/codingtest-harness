package com.duskafka.studybot.progress.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.validation.PageLimits;
import com.duskafka.studybot.progress.service.DaySelfReportService;
import com.duskafka.studybot.progress.service.StudyDayStatusService;
import com.duskafka.studybot.progress.web.StudyDayResponses.RecentSolveResponse;
import com.duskafka.studybot.progress.web.StudyDayResponses.StudyDayStatusResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 오늘 현황과 특정 날 상세 API (api.md 4.4, S10 만들 것 1·2). 권한: 멤버. 권한 검사는 서비스가 {@code StudyAccess}로 한다.
 */
@RestController
@RequestMapping("/api/studies/{studyId}")
@RequiredArgsConstructor
class StudyDayController {

	/** 목록 한 페이지의 최대 크기. 다른 목록과 같다 (api.md 4.4). */
	static final int MAX_PAGE_SIZE = 50;

	private final StudyDayStatusService statusService;

	private final DaySelfReportService selfReportService;

	/** 오늘 현황: 지금 시각이 속한 스터디 일의 멤버별 완료·남음·면제와 최근 풀이. */
	@GetMapping("/today")
	StudyDayStatusResponse today(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId) {
		return StudyDayStatusResponse.from(this.statusService.today(studyId, loginUser.userId()));
	}

	/** 특정 날 상세. 날짜는 ISO 8601 날짜({@code 2026-11-20})이고, 아직 오지 않은 날이면 400이다. */
	@GetMapping("/days/{date}")
	StudyDayStatusResponse day(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return StudyDayStatusResponse.from(this.statusService.day(studyId, loginUser.userId(), date));
	}

	/**
	 * 그날의 수동 인증 (R7, S22). 그날 센 수동 인증을 늦게 낸 것부터 페이지로 모두 준다. 한 줄의 모양은 최근 풀이와 같고
	 * {@code selfReport}가 늘 있다. 최근 풀이에서 빠진 수동 인증에도 반대할 수 있게 한다.
	 */
	@GetMapping("/days/{date}/self-reports")
	PagedModel<RecentSolveResponse> selfReports(@AuthenticationPrincipal LoginUser loginUser,
			@PathVariable long studyId, @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
		return new PagedModel<>(this.selfReportService.list(studyId, loginUser.userId(), date, page, size)
			.map(RecentSolveResponse::from));
	}

}
