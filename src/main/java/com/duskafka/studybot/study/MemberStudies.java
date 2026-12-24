package com.duskafka.studybot.study;

import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.common.time.StudyTimeRule;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 속한 스터디를 배정에 필요한 값({@link MemberStudy})으로 돌려준다. progress가 풀이를 스터디 일에 배정할 때 부른다
 * (progress → study, architecture.md 4.2, S09 만들 것 5).
 */
@Component
@RequiredArgsConstructor
public class MemberStudies {

	private final MembershipRepository membershipRepository;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final Clock clock;

	/** 시각이 속한 UTC 날짜보다, 그 시각의 스터디 일이나 그 전날이 앞설 수 있는 날 수 (시간대 −12:00, 기준 시각 06:00, 유예의 전날). */
	private static final int DAYS_BEHIND_UTC = 2;

	/**
	 * 사용자가 속한 스터디 중 이 시각에 받은 풀이를 지금 배정할 수 있는 곳 (확인 대기 지정). 탈퇴하지 않은 멤버십만 고른다. 탈퇴한 뒤 들어온 풀이는 탈퇴한
	 * 날을 포함해 어느 날에도 세지 않는다 (사람이 정함, 2026-11-25 S09 세션 "활성 멤버십만"). 스터디 ID 순서다. 닫힌 스터디는 {@link #studiesAt}처럼
	 * 고른다.
	 *
	 * <p>이어가기에서 그만한 멤버는 그 예외다. 탈퇴한 뒤에 지정해도, 그 멤버십이 판정받는 날이나 마지막 날의 유예 안에 받은 풀이면 그 스터디가 있다
	 * ({@link MemberStudy#stopped}). 그날이 이미 판정됐으면 부르는 쪽이 그 스터디만 뺀다 (사람이 정함 2026-12-24 PR #139 열린 질문 "판정 전까지는
	 * 세기", "나간 스터디만 빼기").
	 */
	@Transactional(readOnly = true)
	public List<MemberStudy> activeStudiesOf(long userId, Instant receivedAt) {
		return perStudy(this.membershipRepository.findActiveForAssignment(userId, stoppedAfter(receivedAt),
				closedSince(receivedAt)), this.clock.instant(), receivedAt);
	}

	/**
	 * 풀이를 받은 시각에 사용자가 멤버였던 스터디 ({@code joined_at <= t < left_at}). 늦게 처리한 풀이도 받은 시각의 멤버십으로
	 * 센다: 받은 뒤 탈퇴했어도 세고, 받은 뒤 가입한 스터디에는 세지 않는다 (R4 '늦게 처리된 풀이', 사람이 정함 2026-12-18 PR #100, S18).
	 * 스터디 ID 순서다.
	 *
	 * <p>방장의 예약으로 닫힌 스터디도 들어 있다. 닫히는 날까지의 풀이는 닫힌 뒤에 처리해도 센다 (사람이 정함 2026-12-23 S23 세션). 닫히는 날 뒤의
	 * 풀이를 세지 않는 것은 부르는 쪽이 {@link MemberStudy#isOverOn}으로 본다. 계정 삭제로 닫힌 스터디는 받은 뒤 닫혔어도 없다 (R14 예외).
	 *
	 * <p>이어가기에서 그만한 스터디는 탈퇴한 뒤에도 마지막 날의 유예가 끝날 때까지 들어 있다 ({@link MemberStudy#stopped}). 마지막 날로 가지 않는
	 * 풀이를 세지 않는 것도 {@link MemberStudy#isOverOn}이다 (R14 '이어가기에서 그만한 멤버', 사람이 정함 2026-12-23 PR #136 "유예 풀이는 셈",
	 * S27).
	 */
	@Transactional(readOnly = true)
	public List<MemberStudy> studiesAt(long userId, Instant receivedAt) {
		return perStudy(this.membershipRepository.findForAssignmentAt(userId, receivedAt, stoppedAfter(receivedAt),
				closedSince(receivedAt)), receivedAt, receivedAt);
	}

	/**
	 * 멤버십(스터디·ID 순서)을 스터디마다 배정 값 하나로 만든다. 그만한 스터디에 유예 중에 다시 가입하면 멤버십이 둘이라, 하나로 합쳐 한 풀이를 두 번 세지
	 * 않게 한다.
	 */
	private List<MemberStudy> perStudy(List<Membership> memberships, Instant memberAt, Instant receivedAt) {
		Map<Long, List<Membership>> byStudy = memberships.stream()
			.collect(Collectors.groupingBy(Membership::getStudyId, LinkedHashMap::new, Collectors.toList()));
		return byStudy.values()
			.stream()
			.flatMap(sameStudy -> toMemberStudy(sameStudy, ruleVersionsOf(sameStudy.getFirst()), memberAt, receivedAt).stream())
			.toList();
	}

	/** 이 시각의 풀이가 갈 수 있는 가장 이른 스터디 일보다 늦지 않은 날. 이보다 먼저 닫힌 스터디는 읽지 않아도 된다. */
	private static LocalDate closedSince(Instant receivedAt) {
		return receivedAt.atZone(ZoneOffset.UTC).toLocalDate().minusDays(DAYS_BEHIND_UTC);
	}

	/** 이 시각이 마지막 날의 유예 안일 수 있는 그만한 멤버십은 이 시각 뒤에 탈퇴했다 (유예는 길어야 2시간, R1). */
	private static Instant stoppedAfter(Instant receivedAt) {
		return receivedAt.minus(Duration.ofMinutes(StudyTimeRule.MAX_GRACE_MINUTES));
	}

	/**
	 * 그 스터디 일을 담은 기수의 정산이 확정됐는지({@code CLOSED}, R13) 기수 행을 {@code FOR SHARE}로 잠그고 본다. 늦게 처리한 풀이로
	 * 판정을 고치기 직전에 부른다 (R4 '늦게 처리된 풀이'). {@link MemberStudy#isSettledOn}은 배정 앞에서 읽은 값이라 멤버 일 잠금을
	 * 기다리는 사이 정산이 확정됐을 수 있다. 잠근 뒤에는 정산 확정이 부르는 쪽 트랜잭션이 끝날 때까지 기다린다. 기수 밖인 날이면 거짓이다.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockSettledOn(MemberStudy study, LocalDate studyDay) {
		Long seasonId = study.seasonIdOn(studyDay);
		return seasonId != null && this.seasonRepository.lockSettled(seasonId).orElse(false);
	}

	/**
	 * 사용자가 이 스터디의 탈퇴하지 않은 멤버면 그 스터디의 배정 값과 수동 인증·면제권 규칙 항목 (S11). 아니면 빈 값이다. 권한 검사
	 * ({@link StudyAccess})와 같이 스터디 상태는 보지 않는다.
	 */
	@Transactional(readOnly = true)
	public Optional<MemberStudyRules> rulesOf(long studyId, long userId) {
		return this.membershipRepository.findActive(studyId, userId, this.clock.instant()).map(membership -> {
			List<StudyRule> rules = ruleVersionsOf(membership);
			Study study = studyOf(membership);
			return withTerms(toMemberStudy(membership.getJudgedFrom(), rules,
					StudyTimeline.calendar(rules, study.zoneId()), study, null), rules);
		});
	}

	/**
	 * 수동 인증을 내거나 철회할 때의 값 (R7). {@link #rulesOf}와 같고, 이어가기에서 그만한 사람도 마지막 날의 유예가 끝날 때까지 그 마지막 날에는 낼 수
	 * 있다 (R14 '이어가기에서 그만한 멤버', S27). 유예 중에 다시 가입했으면 전날(마지막 날)과 오늘 모두 낼 수 있다.
	 *
	 * @param studyDay 수동 인증을 내거나 철회할 스터디 일
	 */
	@Transactional(readOnly = true)
	public Optional<MemberStudyRules> selfReportRulesOf(long studyId, long userId, LocalDate studyDay) {
		Instant now = this.clock.instant();
		List<Membership> memberships = this.membershipRepository.findActiveOrJustStopped(studyId, userId,
				stoppedAfter(now));
		if (memberships.isEmpty()) {
			return Optional.empty();
		}
		List<StudyRule> rules = ruleVersionsOf(memberships.getFirst());
		return toMemberStudy(memberships, rules, now, now)
			.filter(study -> !study.stopped() || studyDay.equals(study.lastCountedDay()))
			.map(study -> withTerms(study, rules));
	}

	/**
	 * 이어가기에서 그만해 탈퇴했지만 마지막 날의 유예가 아직 끝나지 않은 스터디. '내 풀이'에서 그날의 수동 인증을 낼 때 고른다 (사람이 정함 2026-12-24 S27
	 * 세션 "'내 풀이'에서 고르게"). 내 스터디 목록에는 이미 없다. 다시 가입한 스터디는 뺀다. 스터디 ID 순서다.
	 *
	 * <p>유예가 남았는지는 스터디마다 규칙으로 세야 알 수 있어, 길어야 2시간(R1) 안에 탈퇴한 것을 모두 읽은 뒤 쪽으로 나눈다.
	 *
	 * @param page 0부터
	 */
	@Transactional(readOnly = true)
	public Page<GraceStudy> graceStudiesOf(long userId, int page, int size) {
		Instant now = this.clock.instant();
		List<GraceStudy> open = this.membershipRepository.findJustStopped(userId, now, stoppedAfter(now))
			.stream()
			.map(this::toGraceStudy)
			.filter(study -> now.isBefore(study.graceEndsAt()))
			.toList();
		PageRequest pageable = PageRequest.of(page, size);
		return new PageImpl<>(open.stream().skip(pageable.getOffset()).limit(size).toList(), pageable, open.size());
	}

	private GraceStudy toGraceStudy(Membership stopped) {
		Study study = studyOf(stopped);
		LocalDate lastDay = lastDayOf(stopped);
		return new GraceStudy(study.getId(), study.getName(), study.zoneId().getId(), lastDay,
				StudyTimeline.calendar(ruleVersionsOf(stopped), study.zoneId()).graceEndOf(lastDay));
	}

	/**
	 * 한 스터디의 멤버십으로 배정 값을 만든다.
	 *
	 * <ul>
	 * <li>{@code memberAt}에 멤버면 그 멤버십이다. 그만한 뒤 다시 가입했고 탈퇴한 뒤 마지막 날의 유예 안에 받았으면, 마지막 날도 판정하는 날로 본다. 다시
	 * 가입하면 그다음 날부터 판정하지만(R14), 유예 풀이를 마지막 날에 세는 예외가 먼저다 (S27 판단 기록). 탈퇴하기 전에 받은 풀이는 그 예외가 아니라서 다시
	 * 가입한 멤버십으로 가린다 (R14 '늦게 배정하는 풀이').</li>
	 * <li>멤버가 아니면 그만한 멤버십이 판정받는 날이나 마지막 날의 유예 안에 받았을 때만 있고, 마지막 날까지만 센다.</li>
	 * </ul>
	 *
	 * @param memberships 탈퇴하지 않은 것(많아야 하나)과 이어가기에서 그만한 것. ID 순서라, 유예가 끝나기 전에 받은 첫 멤버십이 받은 시각의 것이다
	 */
	private Optional<MemberStudy> toMemberStudy(List<Membership> memberships, List<StudyRule> rules, Instant memberAt,
			Instant receivedAt) {
		Study study = studyOf(memberships.getFirst());
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		Membership active = memberships.stream()
			.filter(membership -> membership.wasMemberAt(memberAt))
			.findFirst()
			.orElse(null);
		Membership stopped = memberships.stream()
			.filter(membership -> !membership.wasMemberAt(memberAt)
					&& receivedAt.isBefore(calendar.graceEndOf(lastDayOf(membership)))
					&& (active == null || !membership.wasMemberAt(receivedAt)))
			.findFirst()
			.orElse(null);
		if (active == null && stopped == null) {
			return Optional.empty();
		}
		LocalDate judgedFrom = stopped != null ? stopped.getJudgedFrom() : active.getJudgedFrom();
		return Optional
			.of(toMemberStudy(judgedFrom, rules, calendar, study, active == null ? lastDayOf(stopped) : null))
			.filter(found -> !found.stopped() || takesAfterStopping(found, found.studyDayOf(receivedAt)));
	}

	/**
	 * 그만해 탈퇴한 스터디가 이 스터디 일에 받은 풀이를 받는지: 판정받는 날이거나, 마지막 날 뒤(그 유예 안)다. 가입한 날까지와 1기 시작 전처럼 판정하지 않는 날은
	 * 뺀다. 판정이 없어 '판정되기 전까지'에 끝이 없으니, 세면 나간 뒤에도 언제든 그 스터디의 지난 기록을 바꿀 수 있다 (S27 판단 기록).
	 */
	private static boolean takesAfterStopping(MemberStudy stopped, LocalDate studyDay) {
		return stopped.isJudgedOn(studyDay) || stopped.isOverOn(studyDay);
	}

	/** @param stoppedOn 이어가기에서 그만해 탈퇴한 사람이면 그 마지막 날. 멤버면 {@code null} */
	private MemberStudy toMemberStudy(LocalDate judgedFrom, List<StudyRule> rules, RuleVersionCalendar calendar,
			Study study, @Nullable LocalDate stoppedOn) {
		List<MemberStudy.DailyGoal> goals = rules.stream()
			.map(rule -> new MemberStudy.DailyGoal(rule.getEffectiveFrom(), rule.getDailyGoal()))
			.toList();
		List<MemberStudy.SeasonPeriod> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(study.getId())
			.stream()
			.filter(season -> !season.isCancelled())
			.map(season -> new MemberStudy.SeasonPeriod(season.getId(), season.getStartDay(), season.getEndDay(),
					season.getStatus() == SeasonStatus.CLOSED))
			.toList();
		return new MemberStudy(study.getId(), judgedFrom, calendar, goals, seasons,
				stoppedOn != null ? stoppedOn : study.getClosingDay(), stoppedOn != null);
	}

	private static MemberStudyRules withTerms(MemberStudy study, List<StudyRule> rules) {
		return new MemberStudyRules(study,
				rules.stream()
					.map(rule -> new MemberStudyRules.RuleTerms(rule.getEffectiveFrom(), rule.getExemptionsPerSeason(),
							rule.getSelfReportMode()))
					.toList());
	}

	private Study studyOf(Membership membership) {
		return this.studyRepository.findById(membership.getStudyId())
			.orElseThrow(() -> new IllegalStateException("멤버십의 스터디가 없어요: " + membership.getStudyId()));
	}

	private List<StudyRule> ruleVersionsOf(Membership membership) {
		return this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(membership.getStudyId());
	}

	private static LocalDate lastDayOf(Membership stopped) {
		return Objects.requireNonNull(stopped.getLastDay(), "이어가기에서 그만한 멤버십에는 마지막 날이 있어야 해요");
	}

	/**
	 * 이어가기에서 그만해 탈퇴했고 마지막 날의 유예가 남은 스터디.
	 *
	 * @param studyId 스터디 ID
	 * @param name 스터디 이름
	 * @param timezone 스터디 시간대 ID
	 * @param studyDay 마지막 날. 이날의 수동 인증만 낼 수 있다
	 * @param graceEndsAt 이 시각 전까지 낼 수 있다
	 */
	public record GraceStudy(long studyId, String name, String timezone, LocalDate studyDay, Instant graceEndsAt) {
	}

}
