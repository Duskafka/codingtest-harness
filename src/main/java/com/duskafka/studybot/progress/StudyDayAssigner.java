package com.duskafka.studybot.progress;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.LockedAssignmentDay;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.LockedMemberDay;
import com.duskafka.studybot.progress.persistence.StudyDaySolveRepository;
import com.duskafka.studybot.study.MemberStudies;
import com.duskafka.studybot.study.MemberStudy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 풀이를 스터디 일에 배정한다 (R4, R5, 5.5, 부록 D {@code recordSolve}·{@code assignStudyDay}, S09 만들 것 1~6).
 *
 * <p>사용자가 속한 활성 스터디마다 ({@link MemberStudies}) 한 트랜잭션 안에서
 * <ol>
 * <li>계획을 세운다: 시각이 속한 스터디 일 N과, 전날로 배정할 수 있는 후보인지 ({@link AssignmentPlan#of}).</li>
 * <li>잠글 멤버 일 행(후보 전날, N)을 모든 스터디에 걸쳐 모으고, 스터디 일 → 스터디 ID 순서로 행마다
 * {@code INSERT ... ON CONFLICT DO NOTHING} 다음 {@code SELECT ... FOR UPDATE} 한다 ({@link MemberDayKey#LOCK_ORDER}).</li>
 * <li>잠근 전날 행의 지금 상태로 배정할 날을 정하고 ({@link AssignmentPlan#decide}), {@code study_day_solves}에 넣는다
 * (같은 날 같은 문제면 무시, R5). 새로 넣었으면 그 날 멤버 일의 센 수를 다시 센다.</li>
 * </ol>
 *
 * <p>새 풀이({@link #assign})는 받은 시각보다 늦게 처리될 수 있다 (워커 지연·재시도·관리자 재처리, S18). 그래서 받은 시각 기준으로
 * 배정한다 (R4 '늦게 처리된 풀이', 사람이 정함 2026-12-17·18 PR #100).
 * <ul>
 * <li>스터디는 받은 시각에 멤버였던 곳이다 ({@link MemberStudies#studiesAt}).</li>
 * <li>전날이 받은 뒤에 판정됐으면 실패로 판정됐을 때만 전날로 간다 ({@link AssignmentPlan#decide}).</li>
 * <li>배정한 날이 받은 뒤에 판정됐으면 넣고 다시 센 뒤 그날을 다시 판정한다 ({@link LateSolveRejudgment}). 그날의 기수가 정산 확정
 * ({@code CLOSED})이면 판정을 고치지 않고 그 스터디에서는 어느 날에도 세지 않는다.</li>
 * </ul>
 * 받기 전에 판정된 날은 지금처럼 다룬다: 전날이 판정됐으면 N으로 간다.
 *
 * <p>스터디가 닫히는 날(S23) 뒤로 정해진 풀이는 그 스터디에서 어느 날에도 세지 않고, 그날의 멤버 일도 만들지 않는다. 닫히는 날의 유예 안에 받은
 * 풀이는 R4대로 닫히는 날로 갈 수 있다.
 *
 * <p>이어가기에서 그만해 막 탈퇴한 스터디(S27)도 같다. 마지막 날의 유예 안에 받은 풀이만 오고, 그중 R4가 마지막 날로 보내지 않는 풀이(다음 기수 첫날의
 * 풀이)는 세지 않는다 (R14 '이어가기에서 그만한 멤버', {@link MemberStudy#stopped}).
 *
 * <p>확인 대기 지정({@link #assignIdentified}, S10)은 지정할 때 멤버였던 스터디에 넣고, 넣기 전에 배정할 날이 판정됐는지 본다. 이어가기에서 그만해
 * 탈퇴한 스터디에도 판정받는 날의 풀이면 그날이 판정되기 전까지 넣는다 (S27).
 *
 * <p>잠금 순서와 그 이유(교착 방지)는 결정 제안서 007에 있다. 다시 판정은 이미 잠근 행만 고친다. 고칠 날의 기수 행은 멤버 일 행 다음에
 * {@code FOR SHARE}로 잠그고 정산 확정을 다시 본다 ({@link MemberStudies#lockSettledOn}). 그래서 정산 확정과 정정이 겹치지 않는다. 기수
 * 행을 바꾸는 쪽(정산 확정·정산 중 표시·예정 기수의 끝 날짜)은 각자 트랜잭션에서 스터디 행을 잡은 뒤에 바꾼다. 사용자 행은 알림을 받을 사람의 것을 스터디 행보다 먼저
 * {@code FOR KEY SHARE}로만 잡고, 멤버 일 행은 잡지 않는다. 배정도 사용자 행은 {@code FOR KEY SHARE}만 잡으니 교착이 생기지 않는다. 한
 * 트랜잭션이 기수 행을 둘 잠그는 경우(문제가 여럿인 push에서 전날과 그날이 다른 기수이고 둘 다 고칠 때)는 늘 전날 기수 → 그날 기수(기수 번호
 * 순서)다. 정산 확정도 기수 행을 번호 순서로 읽어 바꾼다 ({@code StudySeasons#prepare}). 이 순서를 바꾸면 교착을 다시 따져야 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class StudyDayAssigner implements StudyDayAssignment {

	/** 확인 대기 지정에서 배정할 날이 이미 판정됐을 때의 409 문장 (S10 만들 것 4 '이의가 필요하다는 안내'). */
	static final String JUDGED_DAY_DETAIL = "이미 판정이 끝난 날의 풀이라 문제를 지정할 수 없어요. 판정을 바로잡으려면 이의를 신청해야 해요.";

	/** 그 409의 {@code code}. 화면은 이 코드일 때만 이의 안내를 보여 준다 (사람이 정함, 2026-11-26 "code 속성 추가"). */
	public static final String JUDGED_DAY_CODE = "STUDY_DAY_JUDGED";

	private final MemberStudies memberStudies;

	private final MemberDayRepository memberDays;

	private final StudyDaySolveRepository studyDaySolves;

	private final LateSolveRejudgment lateSolveRejudgment;

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void assign(SolveToAssign solve) {
		List<Target> targets = this.memberStudies.studiesAt(solve.userId(), solve.receivedAt())
			.stream()
			.map(study -> new Target(study, AssignmentPlan.of(study, solve.receivedAt())))
			.toList();
		Map<MemberDayKey, LockedAssignmentDay> locked = lockInOrder(solve, targets);
		for (Target target : targets) {
			Decision decision = decide(target.plan(), locked, true);
			LockedAssignmentDay row = decision.row();
			if (row == null) {
				continue;
			}
			boolean correcting = row.getJudgedAfterReceipt();
			// 앞에서 읽은 기수 상태는 멤버 일 잠금을 기다리는 사이 바뀌었을 수 있어 기수 행을 잠그고 다시 본다. 확정은 되돌아가지 않으니 이미 확정으로 읽었으면 잠그지 않는다
			if (correcting && (target.study().isSettledOn(decision.day())
					|| this.memberStudies.lockSettledOn(target.study(), decision.day()))) {
				// 정산이 확정된 기수의 판정은 고치지 않는다. 그 날에 넣으면 판정과 센 수가 어긋나니 이 스터디에서는 세지 않는다
				log.info("정산이 확정된 기수의 날이라 늦게 처리한 풀이를 세지 않아요: study={}, user={}, day={}, solveRecord={}",
						decision.studyId(), solve.userId(), decision.day(), solve.solveRecordId());
				continue;
			}
			if (insert(solve, decision, row) && correcting) {
				this.lateSolveRejudgment.rejudge(new LateSolveDay(row.getId(), decision.studyId(),
						solve.userId(), decision.day(), target.study().dailyGoalOn(decision.day()),
						target.study().isRestDay(decision.day())));
			}
		}
	}

	/**
	 * 확인 대기에 문제를 지정한 풀이를 배정한다 (R6, S10 만들 것 4). 배정할 날을 모두 정한 뒤, 어느 스터디에서든 다음 중 하나면 아무 데도
	 * 넣지 않고 409를 던진다. 부르는 쪽 트랜잭션이 함께 롤백되어 아무것도 바뀌지 않는다 (사람이 정함, 2026-11-25 S10 세션
	 * "전부 409, 아무것도 안 바꿈"). 판정된 날을 바꾸는 일은 이의(P2)로 한다.
	 * <ul>
	 * <li>배정할 날의 멤버 일이 이미 판정됐다.</li>
	 * <li>유예 안에 받아 전날이 후보였는데 전날이 실패로 판정됐다. 실패는 판정할 때 목표 미달·면제권 없음이었다는 뜻이라, 받은 시각에는
	 * 전날로 갔을 풀이다 (R4·R6 '원래 수신 시각 기준', 사람이 정함, 2026-11-25 S10 세션 "FAIL이면 409"). 전날이 성공이나 면제로
	 * 판정됐으면 R4대로 받은 날로 간다.</li>
	 * </ul>
	 *
	 * <p>이어가기에서 그만해 탈퇴한 스터디에는 배정할 날이 판정되기 전까지 남아 있는 멤버처럼 넣는다. 판정된 뒤면 409를 만들지 않고 그 스터디만 뺀다. 탈퇴한
	 * 사람은 이의를 낼 수 없어서(R11) 409로 막으면 바로잡을 길이 없고, 계속하는 다른 스터디에도 그 풀이를 넣지 못한다 (사람이 정함 2026-12-24 PR #139
	 * 열린 질문 "판정 전까지는 세기", "나간 스터디만 빼기"). 판정하지 않는 날에 받은 풀이면 그 스터디는 {@link MemberStudies#activeStudiesOf}에 없다 (S27 판단 기록).
	 */
	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void assignIdentified(SolveToAssign solve) {
		List<Target> targets = this.memberStudies.activeStudiesOf(solve.userId(), solve.receivedAt())
			.stream()
			.map(study -> new Target(study, AssignmentPlan.of(study, solve.receivedAt())))
			.toList();
		Map<MemberDayKey, LockedAssignmentDay> locked = lockInOrder(solve, targets);
		List<Decision> decisions = new ArrayList<>();
		for (Target target : targets) {
			Decision decision = decide(target.plan(), locked, false);
			if (!decision.judgedDayAtReceipt()) {
				decisions.add(decision);
			}
			else if (!target.study().stopped()) {
				throw new ConflictException(JUDGED_DAY_CODE, JUDGED_DAY_DETAIL);
			}
		}
		for (Decision decision : decisions) {
			LockedAssignmentDay row = decision.row();
			if (row != null) {
				insert(solve, decision, row);
			}
		}
	}

	/** {@code study_day_solves}에 넣고, 새로 넣었으면 그 날 멤버 일의 센 수를 다시 센다. */
	private boolean insert(SolveToAssign solve, Decision decision, LockedAssignmentDay row) {
		int inserted = this.studyDaySolves.insertIfAbsent(decision.studyId(), solve.userId(), decision.day(),
				solve.solveRecordId(), solve.platform(), solve.problemNo());
		if (inserted == 0) {
			return false;
		}
		this.memberDays.recountSolved(row.getId());
		return true;
	}

	/**
	 * 잠근 전날 행의 지금 상태로 배정할 날을 정한다 ({@link AssignmentPlan#decide}).
	 *
	 * @param lateAware 전날이 풀이를 받은 뒤에 판정됐는지 볼지 (새 풀이만 본다)
	 */
	private static Decision decide(AssignmentPlan plan, Map<MemberDayKey, LockedAssignmentDay> locked,
			boolean lateAware) {
		LocalDate previous = plan.previous();
		LockedAssignmentDay previousRow = previous == null ? null : locked.get(plan.rowOf(previous));
		MemberDayState previousState = null;
		if (previousRow != null) {
			previousState = lateAware ? new MemberDayState(previousRow.getJudged(), previousRow.getExemptionUsed(),
					previousRow.getSolvedCount(), previousRow.getJudgedAfterReceipt(), previousRow.getFailed())
					: stateOf(previousRow);
		}
		LocalDate day = plan.decide(previousState);
		return new Decision(plan.studyId(), day, locked.get(plan.rowOf(day)),
				previousRow != null && previousRow.getFailed());
	}

	/** 잠글 행을 모든 스터디에 걸쳐 모아 정해진 순서로 만들고 잠근다. */
	private Map<MemberDayKey, LockedAssignmentDay> lockInOrder(SolveToAssign solve, List<Target> targets) {
		List<MemberDayKey> keys = MemberDayKey
			.inLockOrder(targets.stream().flatMap(target -> target.plan().rowsToLock().stream()).toList());
		Map<MemberDayKey, LockedAssignmentDay> locked = new HashMap<>();
		for (MemberDayKey key : keys) {
			this.memberDays.insertIfAbsent(key.studyId(), solve.userId(), key.studyDay(), key.seasonId());
			LockedAssignmentDay row = this.memberDays
				.lockForAssignment(key.studyId(), solve.userId(), key.studyDay(), solve.receivedAt())
				.orElseThrow(() -> new IllegalStateException("만든 멤버 일 행을 찾지 못했어요: " + key));
			locked.put(key, row);
		}
		return locked;
	}

	/** 잠근 멤버 일 행을 R4 결정에 쓰는 상태로 ({@link AssignmentPlan#decide}). 수동 인증의 전날 확인도 쓴다 (S11). */
	static MemberDayState stateOf(LockedMemberDay row) {
		return new MemberDayState(row.getJudged(), row.getExemptionUsed(), row.getSolvedCount());
	}

	/** 스터디 하나와 그 스터디에서의 배정 계획. */
	private record Target(MemberStudy study, AssignmentPlan plan) {

	}

	/**
	 * 스터디 하나에서 배정할 날과 그날의 잠근 행.
	 *
	 * @param studyId 스터디 ID
	 * @param day 배정할 스터디 일
	 * @param row 그날의 잠근 멤버 일 행. 닫히는 날(S23)이나 그만한 기수의 마지막 날(S27) 뒤라 세지 않으면 {@code null}
	 * @param previousCandidateFailed 전날이 후보(유예 안, 판정 대상, 쉬는 날 아님)였고 실패로 판정됐는지
	 */
	private record Decision(long studyId, LocalDate day, @Nullable LockedAssignmentDay row,
			boolean previousCandidateFailed) {

		/** 받은 시각 기준으로 배정했을 날이 이미 판정됐는지: 배정할 날이 판정됐거나, 전날로 갔을 풀이인데 전날이 실패로 판정됐다. */
		boolean judgedDayAtReceipt() {
			return (this.row != null && this.row.getJudged()) || this.previousCandidateFailed;
		}

	}

}
