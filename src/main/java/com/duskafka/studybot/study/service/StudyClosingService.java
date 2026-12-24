package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyClosingErrors;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonAnswerStore;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방장의 스터디 닫기 예약과 취소 (S23 만들 것 3, R14, R13, 사람이 정함 2026-12-17 PR #100, 2026-12-23 S23 세션). 권한은 방장이다.
 *
 * <p>닫기는 예약이다. 누른 시각이 속한 스터디 일이 닫히는 날이고, 그날까지는 배정·알림·판정이 평소대로다. 판정 배치가 그날을 판정한 트랜잭션에서
 * 스터디를 닫고 기수를 정산 중으로 바꾼다 ({@code study.JudgingDays#markJudged}). 여기서는 그때 쓸 값만 남긴다.
 * <ul>
 * <li>{@code studies.closing_day}: 닫히는 날.</li>
 * <li>오늘을 담은 기수: 끝 날짜를 닫히는 날로 바꾼다. 그래서 그날 판정이 끝나면 지금 있는 길(3.4 'ACTIVE → SETTLING')로 정산 중이 된다.</li>
 * <li>아직 시작하지 않은 기수: {@code CANCELLED}로 바꿔 시작일이 와도 시작하지 않게 한다.</li>
 * <li>이어가기에서 그만하기로 한 멤버: 다음 기수가 없으니 예약해 둔 탈퇴를 비운다. 닫힌 뒤에도 지난 기록을 조회할 수 있게 다른 멤버처럼 남는다. 응답은
 * 남겨 두고, 예약을 취소하면 그 응답대로 되살린다 (S27, 결정 제안서 020).</li>
 * </ul>
 *
 * <p>스터디 행을 먼저 잠그고(결정 제안서 006) 그 뒤의 시각으로 오늘을 센다. 진행 지점도 스터디 행을 잠그고 올리니(그 앞에 방장의 사용자 행을 잡는다), 닫히는 날의
 * 판정과 예약·취소가 겹치지 않는다. 판정은 그날이 끝난 뒤에만 하고 취소는 그날이 끝나기 전에만 되므로 둘이 함께 성공할 수 없다. 사용자 행을 새로 참조하지
 * 않아 사용자 행은 잠그지 않는다 (결정 제안서 011·017).
 */
@Service
@RequiredArgsConstructor
public class StudyClosingService {

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final SeasonRows seasonRows;

	private final MembershipRepository membershipRepository;

	private final SeasonAnswerStore answerStore;

	private final Clock clock;

	/** 오늘까지 하고 닫기로 예약한다. 이미 예약했으면 닫히는 날을 그대로 둔다. 닫혔으면 409 {@value StudyClosingErrors#STUDY_CLOSED}. */
	@Transactional
	public void schedule(long studyId, long actorUserId) {
		Study study = lockAsOwner(studyId, actorUserId);
		Instant now = this.clock.instant();
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		LocalDate today = StudyTimeline.calendar(rules, study.zoneId()).studyDayOf(now);
		requireNotOver(study, today);
		if (study.getClosingDay() != null) {
			return;
		}
		// 배치가 돌기 전이면 오늘을 담은 기수 행이 없을 수 있어 먼저 이어 만든다
		for (Season season : this.seasonRows.extendThrough(studyId, rules, today, now)) {
			if (season.contains(today)) {
				season.endOn(today);
			}
			else if (!season.isStartedOn(today)) {
				season.cancel();
			}
		}
		this.membershipRepository.findStopping(studyId, now).forEach(Membership::continueOn);
		study.scheduleClosing(today);
	}

	/**
	 * 닫기 예약을 취소하고 기수를 예약 전으로 되돌린다. 예약하지 않았으면 아무것도 바꾸지 않는다. 닫히는 날이 끝났으면 409
	 * {@value StudyClosingErrors#STUDY_CLOSED} (사람이 정함 2026-12-23 S23 세션 "그날이 끝날 때까지 취소 가능").
	 *
	 * <p>이번 기수의 끝 날짜는 만들 때처럼 시작일의 규칙 버전으로 다시 센다. 예약한 동안 규칙을 바꿀 수 없고, 시작한 기수의 길이는 바뀌지 않으니(R2)
	 * 예약 전과 같은 날이다.
	 */
	@Transactional
	public void cancel(long studyId, long actorUserId) {
		Study study = lockAsOwner(studyId, actorUserId);
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		Instant now = this.clock.instant();
		requireNotOver(study, calendar.studyDayOf(now));
		LocalDate closingDay = study.getClosingDay();
		if (closingDay == null) {
			return;
		}
		for (Season season : this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId)) {
			if (season.isCancelled()) {
				season.restore();
			}
			else if (season.contains(closingDay)) {
				season.endOn(SeasonRows.endDayOf(season.getStartDay(), rules));
				stopAgain(ContinuationQuestion.of(season, calendar), now);
			}
		}
		study.cancelClosing();
	}

	/**
	 * 이번 기수까지만 한다고 답한 멤버의 탈퇴를 되살린다. 예약한 동안 나갔거나 방장이 된 사람은 뺀다: 방장은 늘 이어간다 (R13, S27, 결정 제안서 020).
	 */
	private void stopAgain(ContinuationQuestion question, Instant now) {
		this.membershipRepository.findAllById(this.answerStore.stoppedMembershipIds(question.seasonId()))
			.stream()
			.filter(membership -> membership.isActive(now) && !membership.isOwner())
			.forEach(membership -> membership.stopAfter(question.lastDay(), question.closesAt()));
	}

	private Study lockAsOwner(long studyId, long actorUserId) {
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.studyAccess.requireOwner(studyId, actorUserId);
		return study;
	}

	private static void requireNotOver(Study study, LocalDate today) {
		if (study.isOverOn(today)) {
			throw StudyClosingErrors.closed();
		}
	}

}
