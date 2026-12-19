package com.duskafka.studybot.progress;

/**
 * 잠근 멤버 일 행의 지금 상태 중 배정에 필요한 것 (R4).
 *
 * @param judged 판정 결과가 있는지 ({@code result}가 있으면 판정함)
 * @param exemptionUsed 면제권을 썼는지 ({@code exemption_used_at})
 * @param solvedCount 센 문제 수 ({@code solved_count})
 * @param judgedAfterReceipt 풀이를 받은 시각보다 뒤에 판정됐는지 ({@code judged_at > received_at}). 받은 시각보다 늦게 처리한 풀이(R4
 * '늦게 처리된 풀이', S18)를 가린다
 * @param failed 실패로 판정됐는지 ({@code result = 'FAIL'})
 */
record MemberDayState(boolean judged, boolean exemptionUsed, int solvedCount, boolean judgedAfterReceipt,
		boolean failed) {

	/** 받은 시각과 판정 순서를 보지 않는 상태 (받기 전에 판정됐거나 판정 전). */
	MemberDayState(boolean judged, boolean exemptionUsed, int solvedCount) {
		this(judged, exemptionUsed, solvedCount, false, false);
	}

}
