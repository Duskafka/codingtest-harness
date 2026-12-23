package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MyMemberDayRow;
import com.duskafka.studybot.progress.persistence.StudyDaySolveRepository;
import com.duskafka.studybot.progress.service.MemberStats.DayResult;
import com.duskafka.studybot.progress.service.MemberStats.PlatformSolves;
import com.duskafka.studybot.study.MemberCalendar;
import com.duskafka.studybot.study.MemberCalendars;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyMember;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 멤버의 기록·통계: 스트릭, 달력, 플랫폼 분포 ({@code GET /api/studies/{id}/stats}, S26 만들 것 1·2). 멤버는 다른 멤버의 것도 본다.
 * 멤버끼리 견주지 않으니 한 번에 한 사람 것만 준다 (사람이 정함 2026-12-23, PR #136 "멤버 모두, 순위는 없이").
 *
 * <p>플랫폼 분포는 이 스터디에서 센 풀이({@code study_day_solves}, R5)다. 인정된 수동 인증은 들어가고, 확인 대기와 세지 않은 풀이는 빠진다.
 *
 * <p>쿼리 수는 날 수와 멤버 수와 상관없다. 오늘 현황처럼 한 스냅샷에서 읽도록 {@code REPEATABLE_READ}다: 조회하는 사이 판정이 바뀌어도 스트릭과 달력이
 * 어긋나지 않는다.
 */
@Service
@RequiredArgsConstructor
public class MemberStatsService {

	static final String MEMBER_NOT_FOUND_DETAIL = "이 스터디의 멤버를 찾을 수 없어요.";

	private final StudyAccess studyAccess;

	private final MemberCalendars memberCalendars;

	private final Streaks streaks;

	private final MemberDayRepository memberDays;

	private final StudyDaySolveRepository studyDaySolves;

	private final UserDirectory userDirectory;

	/**
	 * @param viewerId 보는 사람. 이 스터디의 멤버가 아니면 404
	 * @param userId 볼 사람. {@code null}이면 보는 사람 자신. 지금 멤버가 아니면 404
	 * @param month 달력의 달. {@code null}이면 이번 달. 고를 수 없는 달이면 400 ({@link MemberCalendars#load})
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public MemberStats statsOf(long studyId, long viewerId, @Nullable Long userId, @Nullable YearMonth month) {
		StudyMember viewer = this.studyAccess.requireMember(studyId, viewerId);
		StudyMember member = userId == null || userId == viewerId ? viewer : memberOf(studyId, userId);
		MemberCalendar calendar = this.memberCalendars.load(studyId, member.userId(), month);
		Streak streak = this.streaks.of(member.userId(), Map.of(studyId, member.judgedFrom())).get(studyId);
		List<PlatformSolves> platforms = this.studyDaySolves.countByPlatform(studyId, member.userId())
			.stream()
			.map(row -> new PlatformSolves(row.getPlatform(), row.getCount()))
			.toList();
		return new MemberStats(studyId, profileOf(member.userId()), streak, platforms, calendar.month(),
				calendar.firstMonth(), calendar.today(), resultsOf(studyId, member.userId(), calendar.days()));
	}

	private StudyMember memberOf(long studyId, long userId) {
		if (!this.studyAccess.isActiveMember(studyId, userId)) {
			throw new NotFoundException(MEMBER_NOT_FOUND_DETAIL);
		}
		return this.studyAccess.requireMember(studyId, userId);
	}

	/** 날마다 판정 결과를 붙인다. 결과가 있으면 판정한 날이니 까닭을 비운다. */
	private List<DayResult> resultsOf(long studyId, long userId, List<MemberCalendar.Day> days) {
		Map<LocalDate, JudgmentResult> results = new HashMap<>();
		for (MyMemberDayRow row : this.memberDays.findMyDayRows(userId, List.of(studyId), days.getFirst().studyDay(),
				days.getLast().studyDay())) {
			if (row.result() != null) {
				results.put(row.studyDay(), row.result());
			}
		}
		return days.stream().map(day -> {
			JudgmentResult result = results.get(day.studyDay());
			return new DayResult(day.studyDay(), result, result == null ? day.notJudgedReason() : null);
		}).toList();
	}

	private UserProfile profileOf(long userId) {
		return this.userDirectory.profilesOf(Set.of(userId))
			.stream()
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("사용자가 없어요: " + userId));
	}

}
