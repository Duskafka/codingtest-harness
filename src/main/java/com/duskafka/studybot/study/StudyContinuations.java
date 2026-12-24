package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.SeasonAnswerStore;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.ContinuationQuestion;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다음 기수를 이어갈지 물을 멤버를 고른다 (S27 만들 것 1, R13 '이어가기 확인', 5.13). notification이 부른다 (notification → study,
 * architecture.md 4.2).
 *
 * <p>묻는 기간은 기수의 날짜로만 정한다 ({@link ContinuationQuestion}). 작업이 늦게 돌아도 묻는 사람과 기한은 그대로다. 묻지 않는 스터디와 사람:
 * 혼자 쓰기, 다음 기수가 없는 스터디(닫기 예약·닫힘), 방장, 이미 답한 멤버.
 */
@Component
@RequiredArgsConstructor
public class StudyContinuations {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final SeasonAnswerStore answerStore;

	private final Clock clock;

	/** 질문할 때가 됐는지 볼 스터디: 활성 스터디, ID 순서. */
	@Transactional(readOnly = true)
	public List<Long> activeStudyIds() {
		return this.studyRepository.findActiveIds();
	}

	/**
	 * 지금 질문을 보낼 멤버. 질문 기간이 아니거나 물을 멤버가 없으면 빈 값이다.
	 *
	 * <p>질문이 열린 뒤 가입한 멤버는 뺀다. 화면에서는 답할 수 있다 (S27 판단 기록). 질문이 열린 뒤 방장을 위임해 멤버가 된 옛 방장은 들어간다. 이미 질문을
	 * 만든 멤버인지는 여기서 모른다. 답할 때까지 계속 들어 있으니 부르는 쪽이 알림의 키로 거른다.
	 */
	@Transactional(readOnly = true)
	public Optional<DueQuestion> due(long studyId) {
		Instant now = this.clock.instant();
		Study study = studyOf(studyId);
		return openQuestion(study, now).flatMap(question -> {
			List<Long> userIds = unanswered(studyId, question, now)
				.filter(membership -> !membership.getJoinedAt().isAfter(question.opensAt()))
				.map(Membership::getUserId)
				.toList();
			return userIds.isEmpty() ? Optional.empty()
					: Optional.of(new DueQuestion(studyId, study.getName(), question.seasonSeq(), question.lastDay(),
							question.closesAt(), userIds));
		});
	}

	/**
	 * 그 기수의 질문을 이 사람에게 아직 보낼 까닭이 있는지 (발송 직전 재확인, 5.8). 그새 답했거나, 나갔거나, 방장이 됐거나, 방장이 닫기를 예약했으면
	 * 거짓이다.
	 *
	 * @param lastDay 질문한 기수의 마지막 날
	 */
	@Transactional(readOnly = true)
	public boolean isStillAsked(long studyId, long userId, LocalDate lastDay) {
		Instant now = this.clock.instant();
		return openQuestion(studyOf(studyId), now).filter(question -> question.lastDay().equals(lastDay))
			.filter(question -> unanswered(studyId, question, now)
				.anyMatch(membership -> membership.getUserId() == userId))
			.isPresent();
	}

	private Optional<ContinuationQuestion> openQuestion(Study study, Instant now) {
		if (study.getMode() == StudyMode.SOLO || !study.hasNextSeason()) {
			return Optional.empty();
		}
		RuleVersionCalendar calendar = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(study.getId()), study.zoneId());
		return ContinuationQuestion.openAt(now, study, this.seasonRepository.findByStudyIdOrderBySeqAsc(study.getId()),
				calendar);
	}

	/** 방장이 아니고 아직 답하지 않은 멤버, 멤버십 ID 순서. */
	private Stream<Membership> unanswered(long studyId, ContinuationQuestion question, Instant now) {
		Set<Long> answered = this.answerStore.answeredMembershipIds(question.seasonId());
		return this.membershipRepository.findAllActive(studyId, now)
			.stream()
			.filter(membership -> !membership.isOwner() && !answered.contains(membership.getId()));
	}

	private Study studyOf(long studyId) {
		return this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
	}

	/**
	 * 지금 보낼 질문.
	 *
	 * @param studyId 스터디 ID
	 * @param studyName 스터디 이름 (알림 제목)
	 * @param seasonSeq 기수 번호
	 * @param lastDay 기수의 마지막 스터디 일
	 * @param closesAt 응답 기한: 마지막 날이 끝나는 시각
	 * @param userIds 물을 멤버, 멤버십 ID 순서. 하나 이상이다
	 */
	public record DueQuestion(long studyId, String studyName, int seasonSeq, LocalDate lastDay, Instant closesAt,
			List<Long> userIds) {

		public DueQuestion {
			Objects.requireNonNull(studyName, "studyName");
			Objects.requireNonNull(lastDay, "lastDay");
			Objects.requireNonNull(closesAt, "closesAt");
			userIds = List.copyOf(userIds);
		}

	}

}
