package com.duskafka.studybot.study;

/**
 * 기수의 정산이 확정됐다: 이의 기간(정산 중이 된 뒤 72시간)이 지나 정산 중에서 종료로 바뀌었다 (R13, 5.13, S21). {@link StudySeasons#prepare}가
 * 상태를 바꾼 트랜잭션 안에서 발행한다.
 *
 * <p>study → ledger 화살표가 없어서(architecture.md 4.2) study는 이 이벤트만 발행한다. 받는 쪽(ledger)은 같은 트랜잭션에서 기수 정산 스냅샷을
 * 넣는다 (결정 제안서 010과 같은 방식). 그래서 확정된 기수에는 스냅샷이 있다. 받는 쪽이 실패하면 확정도 롤백되고 다음 판정 배치가 다시 한다.
 *
 * @param studyId 스터디 ID
 * @param seasonId 확정된 기수 행의 ID
 */
public record SeasonSettled(long studyId, long seasonId) {

}
