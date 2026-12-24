package com.duskafka.studybot.study;

import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.common.time.StudyCalendar;
import com.duskafka.studybot.study.StudyDayContext.RosterMember;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.MyStudyRow;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 스터디 목록 한 페이지와 스터디마다 오늘의 맥락 ({@code GET /api/studies}, api.md 4.4, S16). progress가 목록 API를 맡아 오늘 내
 * 상태를 붙일 때 부른다 (progress → study, architecture.md 4.2, 사람이 정함 2026-12-01 "목록 API를 progress 웹으로 옮김").
 *
 * <p>쿼리 수는 페이지의 스터디 수와 관계없다 (architecture.md 6장 ⑤): 목록 페이지(+전체 수), 스터디, 규칙, 기수, 내 멤버십을 한 번씩 읽는다.
 * 날짜·시각·목표·쉬는 요일·판정 여부는 {@link StudyDays#load}와 같게 센다. 판정 여부는 그날 멤버였던 내 멤버십들을
 * {@link StudyDays#rosterOf}로 합쳐 정하므로 같은 날 탈퇴하고 다시 가입한 경우도 오늘 현황과 같다 (R14).
 */
@Component
@RequiredArgsConstructor
public class MyStudyDays {

	private final MembershipRepository membershipRepository;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final Clock clock;

	/**
	 * 탈퇴하지 않은 내 스터디를 최근에 가입한 것부터 한 페이지, 스터디마다 지금 시각이 속한 스터디 일의 맥락과 함께.
	 *
	 * @param page 0부터
	 * @param size 페이지 크기 (부르는 쪽이 범위를 검사한다)
	 */
	@Transactional(readOnly = true)
	public Page<MyStudyDay> page(long userId, int page, int size) {
		Instant now = this.clock.instant();
		Page<MyStudyRow> rows = this.membershipRepository.findMyStudies(userId, now, PageRequest.of(page, size));
		if (rows.isEmpty()) {
			return new PageImpl<>(List.of(), rows.getPageable(), rows.getTotalElements());
		}
		List<Long> studyIds = rows.map(MyStudyRow::id).toList();
		Map<Long, Study> studies = this.studyRepository.findAllById(studyIds)
			.stream()
			.collect(Collectors.toMap(Study::getId, Function.identity()));
		Map<Long, List<StudyRule>> rules = this.ruleRepository.findByStudyIdInOrderByStudyIdAscEffectiveFromAsc(studyIds)
			.stream()
			.collect(Collectors.groupingBy(StudyRule::getStudyId));
		Map<Long, List<Season>> seasons = this.seasonRepository.findByStudyIdInOrderByStudyIdAscSeqAsc(studyIds)
			.stream()
			.collect(Collectors.groupingBy(Season::getStudyId));
		Map<Long, List<Membership>> memberships = this.membershipRepository
			.findByUserIdAndStudyIdInOrderByIdAsc(userId, studyIds)
			.stream()
			.collect(Collectors.groupingBy(Membership::getStudyId));
		return rows.map(row -> dayOf(row, studies.get(row.id()), rules.getOrDefault(row.id(), List.of()),
				seasons.getOrDefault(row.id(), List.of()), memberships.getOrDefault(row.id(), List.of()), now));
	}

	private static MyStudyDay dayOf(MyStudyRow row, Study study, List<StudyRule> rules, List<Season> seasons,
			List<Membership> memberships, Instant now) {
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		LocalDate day = calendar.studyDayOf(now);
		Instant startsAt = calendar.startOf(day);
		Instant endsAt = calendar.startOf(day.plusDays(1));
		boolean inSeason = seasons.stream().anyMatch(season -> season.contains(day));
		List<Membership> during = StudyDays.during(memberships, startsAt, endsAt);
		boolean judged = StudyDays.rosterOf(during, day, inSeason, now).stream().anyMatch(RosterMember::judged);
		StudyRule rule = StudyTimeline.ruleOn(rules, day);
		boolean restDay = StudyCalendar.of(calendar.ruleFor(day)).isRestDay(day);
		return new MyStudyDay(row.id(), row.name(), row.mode(), row.role(), study.zoneId().getId(), day, startsAt, endsAt,
				rule.getDailyGoal(), restDay, judged, study.getClosingDay(), judgedFromOf(memberships, now));
	}

	/** 지금 멤버십이 판정을 시작하는 날. 목록에는 탈퇴하지 않은 내 스터디만 있어서 늘 하나 있다. */
	private static LocalDate judgedFromOf(List<Membership> memberships, Instant now) {
		return memberships.stream()
			.filter(membership -> membership.isActive(now))
			.map(Membership::getJudgedFrom)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("내 스터디 목록에 지금 멤버십이 없는 스터디가 있어요"));
	}

	/**
	 * 내 스터디 하나와 오늘의 맥락.
	 *
	 * @param studyId 스터디 ID
	 * @param name 이름
	 * @param mode 모드
	 * @param role 내 역할
	 * @param timezone 스터디 시간대 ID (스터디 상세의 {@code timezone}과 같은 값)
	 * @param studyDay 지금 시각이 속한 스터디 일
	 * @param startsAt 그날이 시작하는 시각
	 * @param endsAt 그날이 끝나는 시각 (마감)
	 * @param dailyGoal 그날 규칙의 하루 목표
	 * @param restDay 그날 규칙의 쉬는 요일인지
	 * @param judged 나를 그날 판정하는지 (R9 '판정 대상')
	 * @param closingDay 닫히는 날 (S23). 닫기를 예약하지 않았으면 {@code null}. {@code studyDay}가 이날 뒤면 닫힌 스터디다
	 * @param judgedFrom 지금 멤버십이 판정을 시작하는 스터디 일 (R14). 스트릭은 이날부터 센다 (3.1 '다시 가입하면 처음부터', S26)
	 */
	public record MyStudyDay(long studyId, String name, StudyMode mode, MembershipRole role, String timezone,
			LocalDate studyDay, Instant startsAt, Instant endsAt, int dailyGoal, boolean restDay, boolean judged,
			@Nullable LocalDate closingDay, LocalDate judgedFrom) {
	}

}
