package com.duskafka.studybot.progress.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.service.MemberStats;
import com.duskafka.studybot.progress.service.MemberStatsService;
import com.duskafka.studybot.study.NotJudgedReason;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 기록·통계 API (api.md 4.4, S26). 권한: 멤버. 권한 검사는 서비스가 {@code StudyAccess}로 한다. */
@RestController
@RequiredArgsConstructor
class MemberStatsController {

	private final MemberStatsService service;

	/**
	 * 한 멤버의 스트릭, 한 달 달력, 플랫폼 분포.
	 *
	 * @param userId 볼 사람. 없으면 나. 지금 이 스터디의 멤버가 아니면 404
	 * @param month 달력의 달 ({@code 2026-12}). 없으면 이번 달. 스터디를 만든 달부터 이번 달까지가 아니면 400
	 */
	@GetMapping("/api/studies/{studyId}/stats")
	MemberStatsResponse stats(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam(required = false) @Nullable Long userId,
			@RequestParam(required = false) @Nullable YearMonth month) {
		return MemberStatsResponse.from(this.service.statsOf(studyId, loginUser.userId(), userId, month));
	}

	/**
	 * 한 멤버의 기록. 프론트가 쓰는 계약이라 S26 PR 판단 기록에 '꼭 봐 주세요'로 남긴다 (api.md 머리말).
	 *
	 * @param studyId 스터디 ID
	 * @param userId 이 기록의 주인
	 * @param login GitHub 로그인 이름
	 * @param avatarUrl 아바타 주소. 없으면 {@code null}
	 * @param currentStreak 지금 스트릭. {@code GET /api/studies}의 같은 이름과 같은 값이다
	 * @param longestStreak 가장 긴 스트릭. 다시 가입했으면 다시 가입한 뒤의 날로만 센다
	 * @param platforms 이 스터디에서 센 풀이의 플랫폼마다 수. 달과 상관없이 모두 세고, 많은 것부터
	 * @param calendar 한 달 달력
	 */
	record MemberStatsResponse(long studyId, long userId, String login, @Nullable String avatarUrl, int currentStreak,
			int longestStreak, List<PlatformResponse> platforms, CalendarResponse calendar) {

		static MemberStatsResponse from(MemberStats stats) {
			return new MemberStatsResponse(stats.studyId(), stats.profile().userId(), stats.profile().login(),
					stats.profile().avatarUrl(), stats.streak().current(), stats.streak().longest(),
					stats.platforms().stream().map(row -> new PlatformResponse(row.platform(), row.count())).toList(),
					new CalendarResponse(stats.month().toString(), stats.firstMonth().toString(), stats.today(),
							stats.days()
								.stream()
								.map(day -> new CalendarDayResponse(day.studyDay(), day.result(), day.notJudgedReason()))
								.toList()));
		}

	}

	/** 플랫폼 하나에서 센 풀이 수. */
	record PlatformResponse(String platform, long count) {
	}

	/**
	 * 한 달 달력. 날짜는 스터디 일이다 (D7).
	 *
	 * @param month 이 달력의 달 ({@code 2026-12})
	 * @param firstMonth 고를 수 있는 첫 달 (스터디를 만든 달). 마지막 달은 {@code today}가 속한 달이다
	 * @param today 지금 시각이 속한 스터디 일
	 * @param days 그 달 1일부터 말일까지. 이번 달이면 오늘까지
	 */
	record CalendarResponse(String month, String firstMonth, LocalDate today, List<CalendarDayResponse> days) {
	}

	/**
	 * 달력의 하루. 둘 다 {@code null}이면 아직 판정하지 않은 날이다 (판정 전인 오늘 포함).
	 *
	 * @param studyDay 스터디 일
	 * @param result 판정 결과. 있으면 판정한 날이다
	 * @param notJudgedReason 판정하지 않는 까닭: {@code BEFORE_JUDGING}(가입 전, 기수 안에서 가입한 날), {@code AFTER_LEAVING}(나간 뒤),
	 * {@code OUTSIDE_SEASON}(기수 밖). {@code result}가 있으면 {@code null}
	 */
	record CalendarDayResponse(LocalDate studyDay, @Nullable JudgmentResult result,
			@Nullable NotJudgedReason notJudgedReason) {
	}

}
