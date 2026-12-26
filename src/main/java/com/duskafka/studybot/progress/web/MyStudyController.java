package com.duskafka.studybot.progress.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.validation.PageLimits;
import com.duskafka.studybot.progress.ExemptReason;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayStatus;
import com.duskafka.studybot.progress.service.MyStudyTodayService;
import com.duskafka.studybot.progress.service.MyStudyTodayService.MyStudyToday;
import com.duskafka.studybot.study.MembershipRole;
import com.duskafka.studybot.study.MyStudyDays.MyStudyDay;
import com.duskafka.studybot.study.StudyMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 스터디 목록 ({@code GET /api/studies}, api.md 4.4, 권한: 로그인). 한 줄마다 오늘 내 상태({@code today})가 있다 (S16 PR #44 스펙
 * 변경 제안 1). S05에서는 study가 맡았는데, 오늘 상태가 progress의 멤버 일이라 progress로 옮겼다 (사람이 정함 2026-12-01). 페이지
 * 검사와 모양({@link PagedModel})은 S05 그대로다.
 */
@RestController
@RequiredArgsConstructor
class MyStudyController {

	/** 목록 한 페이지의 최대 크기. 목록 API는 전부 페이지네이션한다 (api.md 4.4, Supabase egress). */
	static final int MAX_PAGE_SIZE = 50;

	private final MyStudyTodayService service;

	/** 내 스터디 목록. 최근에 가입한 것부터. */
	@GetMapping("/api/studies")
	PagedModel<MyStudyResponse> list(@AuthenticationPrincipal LoginUser loginUser,
			@RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
		return new PagedModel<>(this.service.page(loginUser.userId(), page, size).map(MyStudyResponse::from));
	}

	/**
	 * 내 스터디 목록의 한 줄 (S05 모양 + {@code today}). 프론트가 쓰는 계약이라 PR 판단 기록 '꼭 봐 주세요'. {@code timezone}은 스터디
	 * 상세의 {@code timezone}과 같은 값이다. 화면 2가 마감을 그 스터디 일 00:00부터 센 시각(24:00)으로 보여 준다 (product.md 2.6 마감
	 * 표기, 사람이 정함 2026-12-12 "목록에 timezone을 더하고 제안", S16 후속 PR 스펙 변경 제안). {@code closingDay}는 스터디 상세의
	 * {@code closingDay}와 같은 값이다. {@code today.studyDay}가 이날 뒤면 닫힌 스터디다 (S23). {@code currentStreak}은 이 스터디에서 요청한 사람의 지금 스트릭이다
	 * (S26, product.md 2.3 '숫자만'). 통계({@code /stats})의 같은 이름과 같은 값이다.
	 */
	record MyStudyResponse(long id, String name, StudyMode mode, MembershipRole myRole, String timezone,
			MyTodayResponse today, @Nullable LocalDate closingDay, int currentStreak) {

		static MyStudyResponse from(MyStudyToday item) {
			MyStudyDay study = item.study();
			return new MyStudyResponse(study.studyId(), study.name(), study.mode(), study.role(), study.timezone(),
					new MyTodayResponse(study.studyDay(), item.progress().status(), item.progress().exemptReason(),
							item.result(), item.solvedCount(), study.dailyGoal(), study.endsAt()),
					study.closingDay(), item.currentStreak());
		}

	}

	/**
	 * 오늘 내 멤버 일. 값의 뜻은 오늘 현황({@code /today})의 같은 이름과 같다.
	 *
	 * @param studyDay 지금 시각이 속한 스터디 일
	 * @param status 완료·남음·면제·판정 안 함
	 * @param exemptReason 면제일 때 까닭 ({@code REST_DAY}, {@code TICKET}). 아니면 {@code null} (스펙 변경 제안, 사람이 정함 2026-12-01)
	 * @param result 판정 결과. 판정 전이면 {@code null}
	 * @param solvedCount 오늘 센 문제 수
	 * @param dailyGoal 오늘 규칙의 하루 목표
	 * @param endsAt 오늘이 끝나는 시각 (마감)
	 */
	record MyTodayResponse(LocalDate studyDay, MemberDayStatus status, @Nullable ExemptReason exemptReason,
			@Nullable JudgmentResult result, int solvedCount, int dailyGoal, Instant endsAt) {
	}

}
