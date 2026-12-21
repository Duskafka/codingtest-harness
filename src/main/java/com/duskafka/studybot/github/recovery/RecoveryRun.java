package com.duskafka.studybot.github.recovery;

/**
 * 복구 작업 한 번의 결과 (S19). 테스트와 로그가 본다.
 *
 * @param listed 전달 목록을 끝까지 읽었는지. 읽지 못했으면 확인 지점을 넘기지 않고 재전송도 요청하지 않는다
 * @param seen 볼 범위 안에서 읽은 전달 수
 * @param queued 새로 요청할 차례로 남긴 GUID 수 (다시 온 전달도 실패해 다시 요청할 차례로 돌린 것 포함)
 * @param accepted GitHub가 받아들인 재전송 요청 수
 * @param failed 실패한 재전송 요청 수
 * @param gaveUp 더 요청하지 않기로 한 GUID 수
 */
public record RecoveryRun(boolean listed, int seen, int queued, int accepted, int failed, int gaveUp) {

	static RecoveryRun listFailed() {
		return new RecoveryRun(false, 0, 0, 0, 0, 0);
	}

}
