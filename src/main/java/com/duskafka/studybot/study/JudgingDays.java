package com.duskafka.studybot.study;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.common.time.StudyCalendar;
import com.duskafka.studybot.study.StudyDayContext.RosterMember;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.persistence.StudyStatus;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 판정 배치가 판정할 날과 대상을 고르고 진행 지점을 올린다 (S12 만들 것 2·3·5, 5.10). judgment가 부른다 (judgment → study,
 * architecture.md 4.2). 멤버 일은 progress가, 판정 규칙은 judgment가 다룬다.
 */
@Component
@RequiredArgsConstructor
public class JudgingDays {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final UserDirectory userDirectory;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/**
	 * 판정 배치가 볼 스터디: 활성 스터디와, 방장의 예약으로 닫혔고 기수 정산이 아직 확정되지 않은 스터디, ID 순서. 뒤의 것은 판정할 날은 없고 정산 확정만
	 * 남아 있다 ({@link StudySeasons#prepare}, R13, S23).
	 */
	@Transactional(readOnly = true)
	public List<Long> activeStudyIds() {
		return this.studyRepository.findIdsToJudge();
	}

	/**
	 * 다음에 판정할 날. 판정 시각이 아직 지나지 않았으면 빈 값이다.
	 *
	 * <ul>
	 * <li>다음에 판정할 날은 진행 지점({@code last_judged_day}) 다음 날이다. 비어 있으면 1기 시작일이다. 1기 시작 전 날은 기수 밖이라 판정하지
	 * 않는다 (R9, OD-07). '어제'가 아니라 아직 판정하지 않은 날을 오래된 순서로 하나씩 고른다 (5.10 처리 순서 2).</li>
	 * <li>닫기를 예약했으면 닫히는 날이 마지막이다. 그날을 판정한 트랜잭션에서 닫히기 때문이다 (R14, S23). 1기가 시작하기 전에 예약했으면 닫히는 날 하루만 고른다. 기수 밖이라 대상은 없고, 그날을
	 * 지나가며 스터디가 닫힌다 ({@link #markJudged}).</li>
	 * <li>판정 시각은 {@link RuleVersionCalendar#judgeAt}(= 다음 날 시작 + 다음 날 규칙의 유예 + 10분, R9)이다.</li>
	 * <li>규칙(목표·쉬는 요일)은 그날의 규칙 버전이다. 오늘 규칙으로 지난 날을 판정하지 않는다 (T11).</li>
	 * <li>대상은 그날 멤버였던 멤버십 중 그날을 판정하는 사람이다: 판정 시작일 이후, 탈퇴한 날까지, 기수 안 (R9, R14). 이어가기에서 그만한 멤버는 이전
	 * 기수 마지막 날까지이고 다음 기수 첫날은 판정하지 않는다 (R14, S27). 같은 날 탈퇴하고 다시 가입한 사람은 한 번만 들어간다. 오늘 현황과 같은
	 * 방식이다 ({@link StudyDays#load}).</li>
	 * </ul>
	 *
	 * <p>쿼리는 스터디·기수·규칙 버전·멤버십 한 번씩이다. 멤버 수와 상관없다 (S12 수용 기준 '쿼리 수').
	 */
	@Transactional(readOnly = true)
	public Optional<JudgingDay> nextDue(long studyId) {
		return nextDay(studyId).filter(next -> next.isDue(this.clock.instant(), Duration.ZERO))
			.map(next -> dayOf(studyId, next.day(), next.seasons(), next.rules(), next.calendar()));
	}

	/**
	 * 판정 시각에서 {@code delay}가 지나고도 판정하지 않은 가장 오래된 날 (S24 판정 지연 알림). 고르는 방법은 {@link #nextDue}와 같다.
	 */
	@Transactional(readOnly = true)
	public Optional<LocalDate> overdueDay(long studyId, Duration delay) {
		return nextDay(studyId).filter(next -> next.isDue(this.clock.instant(), delay)).map(NextDay::day);
	}

	/** 다음에 판정할 날. 판정 시각이 지났는지는 보지 않는다. */
	private Optional<NextDay> nextDay(long studyId) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		// 닫힌 스터디는 판정하지 않는다. 방장의 예약으로 닫혔으면 남은 날이 없고, 계정 삭제로 닫혔으면 남은 날을 판정하지 않는다 (R14 예외, S15 후속, 5.16: 판정 배치·알림 생성이 스터디 목록을 읽은 뒤에 계정 삭제로 닫혀도 건너뛴다)
		if (study.getStatus() != StudyStatus.ACTIVE) {
			return Optional.empty();
		}
		List<Season> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId);
		if (seasons.isEmpty()) {
			return Optional.empty();
		}
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		LocalDate lastJudged = study.getLastJudgedDay();
		LocalDate day = lastJudged == null ? firstDayToJudge(study, seasons.getFirst()) : lastJudged.plusDays(1);
		return Optional.of(new NextDay(day, seasons, rules, calendar));
	}

	private record NextDay(LocalDate day, List<Season> seasons, List<StudyRule> rules, RuleVersionCalendar calendar) {

		boolean isDue(Instant now, Duration delay) {
			return !this.calendar.judgeAt(this.day).plus(delay).isAfter(now);
		}

	}

	/** 처음 판정할 날: 1기 시작일. 1기가 시작하기 전에 닫기를 예약했으면 닫히는 날이다 (S23). */
	private static LocalDate firstDayToJudge(Study study, Season first) {
		LocalDate closingDay = study.getClosingDay();
		return closingDay != null && closingDay.isBefore(first.getStartDay()) ? closingDay : first.getStartDay();
	}

	/**
	 * 판정 배치가 이미 지나간 날(진행 지점 이하)의 판정 대상과 규칙. 관리자 도구의 '특정 스터디·날짜 다시 판정'이 쓴다 (S15 만들 것 5, 5.17).
	 * 대상·규칙·기수는 {@link #nextDue}와 같은 방법으로 고른다. 기수 밖인 날은 대상이 없다 (R9).
	 *
	 * <p>진행 지점 뒤의 날은 거절한다. 그날은 판정 배치가 오래된 순서대로 판정하고 진행 지점·결과 알림까지 맡는다 (5.10).
	 *
	 * @throws NotFoundException 없는 스터디
	 * @throws ConflictException {@code DAY_NOT_JUDGED_YET}: 판정 배치가 아직 그날까지 오지 않음
	 */
	@Transactional(readOnly = true)
	public JudgingDay judgedDay(long studyId, LocalDate day) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		LocalDate lastJudged = study.getLastJudgedDay();
		if (lastJudged == null || day.isAfter(lastJudged)) {
			throw new ConflictException(DAY_NOT_JUDGED_YET,
					"판정 배치가 아직 판정하지 않은 날이에요. 판정 시각이 지나면 판정 배치가 판정해요.");
		}
		List<Season> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId);
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		return dayOf(studyId, day, seasons, rules, calendar);
	}

	/**
	 * 판정에 쓴 규칙 버전의 목표와 벌금 (이의로 다시 판정할 때, S22). 판정된 멤버 일에 남은 규칙 버전으로 찾으니, 판정한 뒤 규칙이 바뀌어도 그날의
	 * 규칙 그대로다 (R2, T11).
	 */
	@Transactional(readOnly = true)
	public JudgedRule judgedRule(long ruleId) {
		StudyRule rule = this.ruleRepository.findById(ruleId)
			.orElseThrow(() -> new IllegalStateException("판정에 쓴 규칙 버전이 없어요: " + ruleId));
		return new JudgedRule(rule.getDailyGoal(), rule.getPenaltyType(), rule.getFineAmount());
	}

	/** 다시 판정할 수 없음: 판정 배치가 아직 그날까지 오지 않음 (409 {@code code}). */
	public static final String DAY_NOT_JUDGED_YET = "DAY_NOT_JUDGED_YET";

	private JudgingDay dayOf(long studyId, LocalDate day, List<Season> seasons, List<StudyRule> rules,
			RuleVersionCalendar calendar) {
		Season season = seasons.stream().filter(row -> row.contains(day)).findFirst().orElse(null);
		List<Long> targets = season == null ? List.of()
				: StudyDays
					.rosterOf(this.membershipRepository.findMembersDuring(studyId, calendar.startOf(day),
							calendar.startOf(day.plusDays(1))), day, true, this.clock.instant())
					.stream()
					.filter(RosterMember::judged)
					.map(RosterMember::userId)
					.toList();
		StudyRule rule = StudyTimeline.ruleOn(rules, day);
		return new JudgingDay(studyId, day, rule.getId(), rule.getDailyGoal(),
				StudyCalendar.of(calendar.ruleFor(day)).isRestDay(day), season == null ? null : season.getId(), targets,
				rule.getPenaltyType(), rule.getFineAmount());
	}

	/**
	 * 하루치 판정을 모두 마쳤을 때 진행 지점을 그날로 올린다 (5.10 처리 순서 3, S12 만들 것 5). 마지막 날까지 판정한 진행 기수는 정산 중이 되고
	 * 그 시각을 남긴다 (R13, 3.4 'ACTIVE → SETTLING'). 닫히는 날이었으면 스터디를 닫는다 (R14, S23). 셋이 한 트랜잭션이라 중간에 실패하면 모두
	 * 되돌아가고, 다음 실행이 그날부터 다시 해서 닫기와 기수 전환은 한 번이다 (R9, 5.10). 판정 결과·진행 지점 저장은 스터디 행 잠금의 범위가 아니다 (결정 제안서 006).
	 *
	 * <p>진행 지점을 실제로 올렸으면 같은 트랜잭션에서 {@link StudyDayJudged}를 발행한다 (S14 만들 것 5, 결정 제안서 010). 받는 쪽(결과
	 * 알림)이 실패하면 이 트랜잭션도 롤백돼 진행 지점이 올라가지 않는다. 이미 올라가 있었으면(두 실행이 겹침) 발행하지 않는다.
	 *
	 * <p>방장에게 결과 알림 행을 넣으면 FK가 방장의 사용자 행을 잡는다. 계정 삭제(사용자 행 → 스터디 행)와 교착하지 않게 방장의 사용자 행을 스터디 행보다 먼저 잡는다
	 * (결정 제안서 011 '잠금', S15 후속). {@link SettlementWeeks#lockDue}처럼 그 사이 방장이 바뀌었으면 올리지 않고 다음 실행이 새 방장으로 다시 한다. 혼자 남은
	 * 방장이 계정을 삭제했으면 스터디가 닫혔으니 그날을 지나가지 않는다 (R14 예외).
	 *
	 * @return 진행 지점을 올렸는지. 이미 그날이거나 그 뒤면 거짓이다. 그 사이 방장이 바뀌었거나 계정을 삭제했어도 거짓이다
	 */
	@Transactional
	public boolean markJudged(long studyId, LocalDate day) {
		long ownerUserId = this.studyRepository.findOwnerId(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		if (!this.userDirectory.holdActive(ownerUserId)
				|| this.studyRepository.advanceLastJudgedDay(studyId, day, ownerUserId) == 0) {
			return false;
		}
		this.seasonRepository.markSettling(studyId, day, this.clock.instant());
		this.studyRepository.closeIfJudgedThrough(studyId, day);
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		RuleVersionCalendar calendar = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId), study.zoneId());
		this.events.publishEvent(new StudyDayJudged(studyId, study.getName(), study.getMode(), study.getOwnerId(), day,
				calendar.startOf(day.plusDays(2))));
		return true;
	}

}
