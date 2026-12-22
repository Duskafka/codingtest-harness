package com.duskafka.studybot.progress;

import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.AppealedMemberDay;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.JudgedMemberDay;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.LockedMemberDay;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 판정 배치가 멤버 일을 잠그고 결과를 남기는 곳 (S12 만들 것 4, 5.10). judgment가 멤버마다 한 트랜잭션 안에서 부른다
 * (judgment → progress, architecture.md 4.2). 결과를 정하는 규칙은 judgment에 있다.
 *
 * <p>한 트랜잭션에 행 하나만 잠근다 (결정 제안서 007). 배정(S09)·면제권(S11)과 같은 행을 잠가서 서로 끼어들지 않는다 (5.10 '늦게 온 풀이와
 * 경합', T8). 쓰기는 네이티브 쿼리로만 한다 ({@link MemberDayRepository} 머리말).
 */
@Component
@RequiredArgsConstructor
public class MemberDayJudgments {

	/** 판정 배치가 정한 결과의 {@code result_source} 값 (data-model '멤버 일 테이블': 값은 S12에서 정함). */
	public static final String BATCH_SOURCE = "BATCH";

	/**
	 * 늦게 처리한 풀이로 자동 정정한 결과의 {@code result_source} 값 (R4 '늦게 처리된 풀이', 사람이 정함 2026-12-18 S18 세션 "LATE_SOLVE,
	 * judged_at 그대로").
	 */
	public static final String LATE_SOLVE_SOURCE = "LATE_SOLVE";

	/** 방장이 인정한 이의로 고친 결과의 {@code result_source} 값 (pseudocode '이의 결정', S22). */
	public static final String APPEAL_SOURCE = "APPEAL";

	private final MemberDayRepository memberDays;

	/**
	 * 멤버 일 행을 잠근다. 없으면 만든다 (센 수 0, 미판정). 풀이도 면제권도 없던 멤버도 판정 결과를 남겨야 해서다 (3.4 '판정 배치가 행을 만듦').
	 *
	 * @param seasonId 그날을 담은 기수 행 (새로 만들 때 채움)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public JudgingState lock(long studyId, long userId, LocalDate studyDay, @Nullable Long seasonId) {
		this.memberDays.insertIfAbsent(studyId, userId, studyDay, seasonId);
		LockedMemberDay locked = this.memberDays.lock(studyId, userId, studyDay)
			.orElseThrow(() -> new IllegalStateException("만든 멤버 일 행이 없어요"));
		return new JudgingState(locked.getId(), locked.getSolvedCount(), locked.getExemptionUsed(), locked.getJudged());
	}

	/**
	 * 판정 결과를 남긴다. 결과가 이미 있으면 바꾸지 않는다. {@link #lock}으로 잠근 뒤 같은 트랜잭션에서 부른다.
	 *
	 * @param ruleId 판정에 쓴 규칙 버전 (T11)
	 * @param seasonId 그날을 담은 기수 행. 행에 비어 있으면 채운다
	 * @return 남겼는지
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean record(long memberDayId, JudgmentResult result, long ruleId, @Nullable Long seasonId,
			Instant judgedAt) {
		return this.memberDays.recordJudgment(memberDayId, result.name(), BATCH_SOURCE, judgedAt, ruleId, seasonId) == 1;
	}

	/**
	 * 판정된 멤버 일 행을 잠그고 판정 결과와 그 판정에 쓰는 값을 읽는다 (늦게 처리한 풀이의 자동 정정, S18). 배정이 이미 잠근 행이다.
	 *
	 * @throws IllegalStateException 행이 없거나 판정 전임
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public JudgedDayState lockJudged(long memberDayId) {
		JudgedMemberDay row = this.memberDays.lockJudged(memberDayId)
			.orElseThrow(() -> new IllegalStateException("멤버 일 행이 없어요: " + memberDayId));
		String result = row.getResult();
		if (result == null) {
			throw new IllegalStateException("판정 전인 멤버 일이에요: " + memberDayId);
		}
		return new JudgedDayState(memberDayId, JudgmentResult.valueOf(result), row.getSolvedCount(),
				row.getExemptionUsed());
	}

	/** 한 사람의 그날 멤버 일 (이의 신청, S22). 행이 없으면 빈 값이다. 잠그지 않는다. */
	@Transactional(readOnly = true)
	public Optional<AppealedDay> findForAppeal(long studyId, long userId, LocalDate studyDay) {
		return this.memberDays.findForAppeal(studyId, userId, studyDay).map(MemberDayJudgments::appealedDay);
	}

	/** 멤버 일의 지금 {@code version}. 이의 결정이 잠그기 전에 읽어 두고, 잠근 뒤의 값과 견준다 (5.12 '동시 결정', S22). */
	@Transactional(readOnly = true)
	public int versionOf(long memberDayId) {
		return this.memberDays.findVersion(memberDayId)
			.orElseThrow(() -> new IllegalStateException("멤버 일 행이 없어요: " + memberDayId));
	}

	/** 이의로 고칠 멤버 일을 잠그고 지금 값을 읽는다 (S22). 판정 전이어도 된다 (수동 인증 반대는 판정 전에도 인정한다, R7). */
	@Transactional(propagation = Propagation.MANDATORY)
	public AppealedDay lockForAppeal(long memberDayId) {
		return this.memberDays.lockForAppeal(memberDayId)
			.map(MemberDayJudgments::appealedDay)
			.orElseThrow(() -> new IllegalStateException("멤버 일 행이 없어요: " + memberDayId));
	}

	private static AppealedDay appealedDay(AppealedMemberDay row) {
		String result = row.getResult();
		return new AppealedDay(row.getId(), row.getStudyId(), row.getUserId(), row.getSeasonId(), row.getRuleId(),
				result == null ? null : JudgmentResult.valueOf(result), row.getJudgedAt(), row.getSolvedCount(),
				row.getExemptionUsed(), row.getVersion());
	}

	/**
	 * 판정이 실패로 남긴 멤버 일을 ID 순서로 {@code limit}개까지 읽는다 (P1 기간 원장 백필, S20 만들 것 3). 이의·자동 정정이 정한 결과는 뺀다.
	 * 잠그지 않으니, 쓰기 전에 {@link #lockBatchFailure}로 다시 확인한다.
	 *
	 * @param afterId 이 ID 다음부터. 처음이면 0
	 */
	@Transactional(readOnly = true)
	public List<FailedMemberDay> batchFailuresAfter(long afterId, int limit) {
		return this.memberDays.findFailures(BATCH_SOURCE, afterId, limit)
			.stream()
			.map(row -> new FailedMemberDay(row.getId(), row.getStudyId(), row.getUserId(), row.getSeasonId(),
					row.getRuleId()))
			.toList();
	}

	/**
	 * 멤버 일 행을 잠그고 아직 판정이 남긴 실패인지 본다. 읽은 뒤 잠그기 전에 늦게 처리한 풀이가 성공으로 고쳤을 수 있다 (S20 백필).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lockBatchFailure(long memberDayId) {
		return this.memberDays.lockFailure(memberDayId, BATCH_SOURCE).orElse(false);
	}

	/** 멤버 일들의 스터디 일. 쿼리 한 번으로 가져온다. 없는 ID는 빠진다 (원장 조회, S20). */
	@Transactional(readOnly = true)
	public Map<Long, LocalDate> studyDaysOf(Collection<Long> memberDayIds) {
		if (memberDayIds.isEmpty()) {
			return Map.of();
		}
		return this.memberDays.findStudyDays(memberDayIds)
			.stream()
			.collect(Collectors.toMap(MemberDayRepository.MemberDayDate::getId,
					MemberDayRepository.MemberDayDate::getStudyDay));
	}

	/**
	 * 판정 결과를 고친다. 판정 시각·규칙 버전은 그대로이고 낙관적 잠금 값이 오른다. 결과가 {@code from}일 때만 고친다. {@link #lockJudged}나
	 * {@link #lockForAppeal}로 잠근 뒤 같은 트랜잭션에서 부른다.
	 *
	 * @param source 고친 곳 ({@link #LATE_SOLVE_SOURCE}, {@link #APPEAL_SOURCE})
	 * @return 고쳤는지
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean correct(long memberDayId, JudgmentResult from, JudgmentResult to, String source) {
		return this.memberDays.correctResult(memberDayId, from.name(), to.name(), source) == 1;
	}

}
