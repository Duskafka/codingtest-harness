package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyClosingErrors;
import com.duskafka.studybot.study.StudyMember;
import com.duskafka.studybot.study.persistence.ContinuationAnswer;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonAnswerStore;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다음 기수를 이어갈지에 대한 멤버의 응답 (S27 만들 것 2·3, R13 '이어가기 확인', R14 '이어가기에서 그만한 멤버', 결정 제안서 020).
 *
 * <p>그만하면 마지막 날이 끝나는 시각을 그 자리에서 {@code left_at}에 남긴다. 그 시각부터는 저절로 멤버가 아니라서, 나중에 탈퇴시키는 작업이 없고 배치가
 * 늦어도 달라지지 않는다. 이어가기로 바꾸면 비운다.
 *
 * <p>스터디 행을 먼저 잠가 위임·탈퇴·내보내기·닫기 예약과 차례로 실행한다 (결정 제안서 006). 사용자 행을 새로 참조하지 않아 사용자 행은 잠그지 않는다
 * (결정 제안서 011).
 */
@Service
@RequiredArgsConstructor
public class SeasonContinuationService {

	/** 방장의 응답 (409 {@code code}). 방장은 늘 이어가서 묻지 않는다. 혼자 쓰기 스터디도 같다 (R13). */
	public static final String OWNER_ALWAYS_CONTINUES = "OWNER_ALWAYS_CONTINUES";

	/** 아직 묻지 않은 기수의 응답 (409 {@code code}). */
	public static final String CONTINUATION_NOT_OPEN = "CONTINUATION_NOT_OPEN";

	/** 마지막 날이 끝난 기수의 응답 (409 {@code code}). */
	public static final String CONTINUATION_CLOSED = "CONTINUATION_CLOSED";

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final SeasonAnswerStore answerStore;

	private final ClosingState closingState;

	private final Clock clock;

	/**
	 * 답하거나 답을 바꾼다. 질문이 열린 뒤 마지막 날이 끝날 때까지 몇 번이든 바꿀 수 있고 마지막 값이 쓰인다 (R13).
	 *
	 * <ul>
	 * <li>멤버가 아니면 404 (T19). 방장이면 409 {@value #OWNER_ALWAYS_CONTINUES}.</li>
	 * <li>다음 기수가 없으면 409: 닫혔으면 {@value StudyClosingErrors#STUDY_CLOSED}, 닫기를 예약했으면
	 * {@value StudyClosingErrors#STUDY_CLOSING}.</li>
	 * <li>아직 묻지 않은 기수면 409 {@value #CONTINUATION_NOT_OPEN}, 마지막 날이 끝난 기수면 409
	 * {@value #CONTINUATION_CLOSED}.</li>
	 * </ul>
	 *
	 * @param seasonSeq 답하는 기수의 번호. 오래 열어 둔 화면이 다음 기수에 잘못 답하지 않게 받는다
	 */
	@Transactional
	public void answer(long studyId, long userId, int seasonSeq, ContinuationAnswer answer) {
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		StudyMember me = this.studyAccess.requireMember(studyId, userId);
		if (me.isOwner()) {
			throw new ConflictException(OWNER_ALWAYS_CONTINUES,
					"방장은 늘 다음 기수로 이어가요. 그만하려면 방장을 넘긴 뒤 탈퇴하거나 스터디 닫기를 예약해 주세요.");
		}
		Instant now = this.clock.instant();
		this.closingState.requireNotClosing(study, now);
		ContinuationQuestion question = openQuestion(study, seasonSeq, now);
		Membership membership = this.membershipRepository.findActive(studyId, userId, now)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.answerStore.save(question.seasonId(), membership.getId(), answer, now);
		if (answer == ContinuationAnswer.STOP) {
			membership.stopAfter(question.lastDay(), question.closesAt());
		}
		else {
			membership.continueOn();
		}
	}

	private ContinuationQuestion openQuestion(Study study, int seasonSeq, Instant now) {
		Season season = this.seasonRepository.findByStudyIdOrderBySeqAsc(study.getId())
			.stream()
			.filter(candidate -> candidate.getSeq() == seasonSeq && !candidate.isCancelled())
			.findFirst()
			.orElseThrow(SeasonContinuationService::notOpen);
		RuleVersionCalendar calendar = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(study.getId()), study.zoneId());
		ContinuationQuestion question = ContinuationQuestion.of(season, calendar);
		if (question.isClosedAt(now)) {
			throw new ConflictException(CONTINUATION_CLOSED, "이번 기수의 마지막 날이 끝나서 답을 바꿀 수 없어요.");
		}
		if (question.isBeforeOpening(now)) {
			throw notOpen();
		}
		return question;
	}

	private static ConflictException notOpen() {
		return new ConflictException(CONTINUATION_NOT_OPEN,
				"아직 물어보지 않았어요. 기수가 끝나기 " + ContinuationQuestion.DAYS_BEFORE_END + "일 전부터 답할 수 있어요.");
	}

}
