package com.duskafka.studybot.progress;

/**
 * 받은 시각보다 늦게 처리한 풀이를, 받은 뒤에 판정된 날에 넣었을 때 그날을 다시 판정한다 (R4 '늦게 처리된 풀이', R9, 사람이 정함
 * 2026-12-17·18 PR #100, S18). 배정({@link StudyDayAssigner})이 부른다.
 *
 * <p>판정 규칙은 judgment에 있으므로 progress가 이 인터페이스를 정하고 judgment가 구현한다. 의존 방향(judgment → progress)을
 * 거스르지 않으려는 것이다 (결정 제안서 015, 결정 제안서 011과 같은 방식).
 *
 * <p>지킬 것
 * <ul>
 * <li>배정과 같은 트랜잭션 안에서 동기로 불린다. 멤버 일 행은 배정이 이미 잠갔고 센 수도 다시 셌다. 예외를 던지면 배정과 풀이 기록이 함께
 * 롤백된다.</li>
 * <li>결과가 바뀔 때만 고친다. 판정 시각은 그대로 두고 결과를 정한 곳을 {@link MemberDayJudgments#LATE_SOLVE_SOURCE}로 남긴다.</li>
 * <li>다른 멤버 일 행을 잠그지 않는다 (결정 제안서 007의 잠금 순서).</li>
 * </ul>
 */
public interface LateSolveRejudgment {

	/** 그날을 다시 판정해 결과가 바뀌면 고친다. */
	void rejudge(LateSolveDay day);

}
