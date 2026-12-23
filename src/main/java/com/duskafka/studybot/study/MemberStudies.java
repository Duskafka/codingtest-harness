package com.duskafka.studybot.study;

import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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

	/** 시각이 속한 UTC 날짜보다, 그 시각의 스터디 일이나 그 전날이 앞설 수 있는 날 수 (시간대 −12:00, 기준 시각 06:00, 유예의 전날). */
	private static final int DAYS_BEHIND_UTC = 2;

	/**
	 * 사용자가 속한 스터디 중 이 시각의 풀이를 받을 수 있는 곳. 탈퇴하지 않은 멤버십만 고른다. 탈퇴한 뒤 들어온 풀이는 탈퇴한 날을 포함해 어느 날에도
	 * 세지 않는다 (사람이 정함, 2026-11-25 S09 세션 "활성 멤버십만"). 스터디 ID 순서다. 닫힌 스터디는 {@link #studiesAt}처럼 고른다.
	 */
	@Transactional(readOnly = true)
	public List<MemberStudy> activeStudiesOf(long userId, Instant receivedAt) {
		return this.membershipRepository.findActiveForAssignment(userId, closedSince(receivedAt))
			.stream()
			.map(this::toMemberStudy)
			.toList();
	}

	/**
	 * 풀이를 받은 시각에 사용자가 멤버였던 스터디 ({@code joined_at <= t < left_at}). 늦게 처리한 풀이도 받은 시각의 멤버십으로
	 * 센다: 받은 뒤 탈퇴했어도 세고, 받은 뒤 가입한 스터디에는 세지 않는다 (R4 '늦게 처리된 풀이', 사람이 정함 2026-12-18 PR #100, S18).
	 * 스터디 ID 순서다.
	 *
	 * <p>방장의 예약으로 닫힌 스터디도 들어 있다. 닫히는 날까지의 풀이는 닫힌 뒤에 처리해도 센다 (사람이 정함 2026-12-23 S23 세션). 닫히는 날 뒤의
	 * 풀이를 세지 않는 것은 부르는 쪽이 {@link MemberStudy#isOverOn}으로 본다. 계정 삭제로 닫힌 스터디는 받은 뒤 닫혔어도 없다 (R14 예외).
	 */
	@Transactional(readOnly = true)
	public List<MemberStudy> studiesAt(long userId, Instant receivedAt) {
		return this.membershipRepository.findForAssignmentAt(userId, receivedAt, closedSince(receivedAt))
			.stream()
			.map(this::toMemberStudy)
			.toList();
	}

	/** 이 시각의 풀이가 갈 수 있는 가장 이른 스터디 일보다 늦지 않은 날. 이보다 먼저 닫힌 스터디는 읽지 않아도 된다. */
	private static LocalDate closedSince(Instant receivedAt) {
		return receivedAt.atZone(ZoneOffset.UTC).toLocalDate().minusDays(DAYS_BEHIND_UTC);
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
		return this.membershipRepository.findByStudyIdAndUserIdAndLeftAtIsNull(studyId, userId).map(membership -> {
			List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
			List<MemberStudyRules.RuleTerms> terms = rules.stream()
				.map(rule -> new MemberStudyRules.RuleTerms(rule.getEffectiveFrom(), rule.getExemptionsPerSeason(),
						rule.getSelfReportMode()))
				.toList();
			return new MemberStudyRules(toMemberStudy(membership, rules), terms);
		});
	}

	private MemberStudy toMemberStudy(Membership membership) {
		return toMemberStudy(membership,
				this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(membership.getStudyId()));
	}

	private MemberStudy toMemberStudy(Membership membership, List<StudyRule> rules) {
		long studyId = membership.getStudyId();
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new IllegalStateException("멤버십의 스터디가 없어요: " + studyId));
		ZoneId zoneId = study.zoneId();
		RuleVersionCalendar calendar = RuleVersionCalendar.of(rules.stream()
			.map(rule -> new RuleVersionCalendar.Version(rule.getEffectiveFrom(), rule.toTimeRule(zoneId)))
			.toList());
		List<MemberStudy.DailyGoal> goals = rules.stream()
			.map(rule -> new MemberStudy.DailyGoal(rule.getEffectiveFrom(), rule.getDailyGoal()))
			.toList();
		List<MemberStudy.SeasonPeriod> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId)
			.stream()
			.filter(season -> !season.isCancelled())
			.map(season -> new MemberStudy.SeasonPeriod(season.getId(), season.getStartDay(), season.getEndDay(),
					season.getStatus() == SeasonStatus.CLOSED))
			.toList();
		return new MemberStudy(studyId, membership.getJudgedFrom(), calendar, goals, seasons, study.getClosingDay());
	}

}
