package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.StudyDayContext.RosterMember;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 멤버의 한 달에서 판정하는 날과 판정하지 않는 날을 가른다 ({@link MemberCalendar}). progress가 통계의 달력을 만들 때 부른다
 * (progress → study, architecture.md 4.2, S26 만들 것 2). 권한 검사는 하지 않는다. 부르는 쪽이 먼저 {@link StudyAccess}로 한다.
 *
 * <p>그날 멤버였는지와 판정 대상인지는 오늘 현황·판정 배치와 같은 규칙({@link StudyDays#during}, {@link StudyDays#rosterOf})으로 본다. 쿼리는
 * 스터디·규칙 버전·기수·이 멤버의 멤버십 한 번씩이고 날 수와 상관없다.
 */
@Component
@RequiredArgsConstructor
public class MemberCalendars {

	static final String FUTURE_MONTH_DETAIL = "아직 오지 않은 달이에요.";

	static final String BEFORE_STUDY_MONTH_DETAIL = "스터디가 생기기 전 달이에요.";

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final Clock clock;

	/**
	 * 고를 수 있는 달은 스터디를 만든 달부터 이번 달까지다. 그 밖이면 400이다. 달과 오늘은 스터디 일로 센다 (D7).
	 *
	 * @param month 달. {@code null}이면 이번 달
	 */
	@Transactional(readOnly = true)
	public MemberCalendar load(long studyId, long userId, @Nullable YearMonth month) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		RuleVersionCalendar calendar = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId), study.zoneId());
		Instant now = this.clock.instant();
		LocalDate today = calendar.studyDayOf(now);
		YearMonth thisMonth = YearMonth.from(today);
		YearMonth firstMonth = YearMonth.from(calendar.studyDayOf(study.getCreatedAt()));
		YearMonth selected = month == null ? thisMonth : month;
		if (selected.isAfter(thisMonth)) {
			throw new BadRequestException(FUTURE_MONTH_DETAIL);
		}
		if (selected.isBefore(firstMonth)) {
			throw new BadRequestException(BEFORE_STUDY_MONTH_DETAIL);
		}
		List<Season> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId);
		List<Membership> memberships = this.membershipRepository.findByUserIdAndStudyIdInOrderByIdAsc(userId,
				List.of(studyId));
		LocalDate last = selected.equals(thisMonth) ? today : selected.atEndOfMonth();
		List<MemberCalendar.Day> days = selected.atDay(1)
			.datesUntil(last.plusDays(1))
			.map(day -> new MemberCalendar.Day(day, notJudgedReasonOf(day, calendar, seasons, memberships, now)))
			.toList();
		return new MemberCalendar(selected, firstMonth, today, days);
	}

	private static @Nullable NotJudgedReason notJudgedReasonOf(LocalDate day, RuleVersionCalendar calendar,
			List<Season> seasons, List<Membership> memberships, Instant now) {
		Instant startsAt = calendar.startOf(day);
		List<Membership> during = StudyDays.during(memberships, startsAt, calendar.startOf(day.plusDays(1)));
		if (during.isEmpty()) {
			// 그날 멤버가 아니었다. 그 전에 가입한 적이 있으면 나간 뒤다.
			boolean joinedBefore = memberships.stream().anyMatch(membership -> membership.getJoinedAt().isBefore(startsAt));
			return joinedBefore ? NotJudgedReason.AFTER_LEAVING : NotJudgedReason.BEFORE_JUDGING;
		}
		if (seasons.stream().noneMatch(season -> season.contains(day))) {
			return NotJudgedReason.OUTSIDE_SEASON;
		}
		boolean judged = StudyDays.rosterOf(during, day, true, now).stream().anyMatch(RosterMember::judged);
		return judged ? null : NotJudgedReason.BEFORE_JUDGING;
	}

}
