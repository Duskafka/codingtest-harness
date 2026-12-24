package com.duskafka.studybot.study;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.persistence.StudyStatus;
import com.duskafka.studybot.study.service.SeasonRows;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기수 시작 처리와 정산 확정 (S12 만들 것 6, R13, 5.13, 5.10 처리 순서 4). 판정 배치(judgment)가 판정 전에 스터디마다 부른다
 * (judgment → study, architecture.md 4.2).
 */
@Component
@RequiredArgsConstructor
public class StudySeasons {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final SeasonRows seasonRows;

	private final UserDirectory userDirectory;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/**
	 * 스터디의 기수 행을 오늘에 맞춘다. 다시 불러도 안전하다.
	 *
	 * <ol>
	 * <li>마지막 기수 행이 시작했으면(시작일 ≤ 오늘) 다음 기수 행을 예정으로 만든다 ({@link SeasonRows#extendThrough}). 그래서 늘 한 기수 앞서
	 * 있고, 새 기수 첫날이 시작되는 순간부터 기수 안이다 (5.13). 닫기를 예약한 스터디는 이번 기수가 마지막이라 만들지 않는다 (S23).</li>
	 * <li>시작일이 된 예정 기수를 진행으로 바꾼다.</li>
	 * <li>정산 중이 된 지 72시간이 지난 기수를 종료로 바꾼다 (사람이 정함, 2026-11-27 "실제 판정 시각 + 72시간"). 바꾼 기수마다 같은 트랜잭션에서
	 * {@link SeasonSettled}를 발행한다 (기수 정산 스냅샷, S21).</li>
	 * </ol>
	 *
	 * <p>방장의 예약으로 닫힌 스터디는 3만 한다: 마지막 기수의 정산은 닫힌 뒤에 확정된다 (R13, S23).
	 *
	 * <p>오늘은 규칙 버전을 반영해 센 스터디 일이다. 스터디 행을 잠그고 한다 (결정 제안서 006). 규칙 변경이 다음 기수 행의 끝 날짜를 다시 세는
	 * 것과 겹치지 않게 하려는 것이다. 판정과 따로 짧은 트랜잭션이다: 판정과 묶으면 따라잡는 동안 초대 수락·규칙 변경이 기다린다.
	 * {@code (study_id, seq)} UNIQUE가 마지막 방어선이다.
	 *
	 * <p>확정하면 멤버마다 요약 알림 행을 넣고 (S27), 그 FK가 멤버의 사용자 행을 잡는다. 계정 삭제(사용자 행 → 스터디 행)와 교착하지 않게, 확정할 기수가 있으면
	 * 지금 멤버의 사용자 행을 스터디 행보다 먼저 잡는다 (결정 제안서 011 '잠금'). 그래서 확정할지는 스터디 행을 기다리기 전의 시각으로 정한다. 기다리는 사이 72시간이
	 * 지난 기수는 다음 실행이 확정한다. 기다리는 사이 가입한 멤버가 벌써 계정을 삭제하는 중일 때도 다음 실행이 확정한다 ({@link #holdsEveryMember}).
	 *
	 * @throws IllegalStateException 규칙 버전이 없을 때
	 */
	@Transactional
	public void prepare(long studyId) {
		Instant settledBy = this.clock.instant();
		boolean due = this.seasonRepository.existsByStudyIdAndStatusAndSettlingStartedAtLessThanEqual(studyId,
				SeasonStatus.SETTLING, settledBy.minus(Season.SETTLEMENT_PERIOD));
		Set<Long> heldFirst = due ? Set.copyOf(this.membershipRepository.findActiveUserIds(studyId, settledBy))
				: Set.of();
		this.userDirectory.holdAllActive(heldFirst);
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		boolean closed = study.getStatus() == StudyStatus.CLOSED;
		// 계정 삭제로 닫힌 스터디는 다음 기수를 만들거나 기수 상태를 바꾸지 않는다. 계정 삭제와 같은 스터디 행 잠금 뒤에 본다 (S15 후속, 5.16: 판정 배치·알림 생성이 스터디 목록을 읽은 뒤에 계정 삭제로 닫혀도 건너뛴다)
		if (closed && study.getClosingDay() == null) {
			return;
		}
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		Instant now = this.clock.instant();
		LocalDate today = StudyTimeline.calendar(rules, study.zoneId()).studyDayOf(now);
		List<Season> seasons = study.getClosingDay() == null
				? this.seasonRows.extendThrough(studyId, rules, today, now)
				: this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId);
		boolean settles = due && holdsEveryMember(studyId, heldFirst, now);
		for (Season season : seasons) {
			if (!closed) {
				season.activateIfStarted(today);
			}
			if (settles && season.closeIfSettled(settledBy)) {
				// 기수 행을 먼저 고쳐, 그 행을 FOR SHARE로 잡고 있는 늦은 풀이 정정(SeasonRepository#lockSettled)이 끝난 뒤에 원장을 더하게 한다
				this.seasonRepository.flush();
				this.events.publishEvent(new SeasonSettled(studyId, season.getId()));
			}
		}
	}

	/**
	 * 지금 멤버의 사용자 행을 모두 잡았는지 본다. 스터디 행을 기다리는 사이 가입한 멤버의 행은 기다리지 않고 잡아 본다. 스터디 행을 잡은 채 기다리면 그 사람의 계정 삭제와
	 * 교착한다. 잡지 못한 사람을 빼고 확정하면, 삭제가 409로 거절됐을 때 그 사람만 요약 알림을 받지 못한다. 다음 실행은 그 사람의 행까지 먼저 잡으니 거듭 미뤄지지 않는다.
	 */
	private boolean holdsEveryMember(long studyId, Set<Long> heldFirst, Instant now) {
		return this.membershipRepository.findActiveUserIds(studyId, now)
			.stream()
			.allMatch(userId -> heldFirst.contains(userId) || this.userDirectory.tryHoldActive(userId));
	}

}
