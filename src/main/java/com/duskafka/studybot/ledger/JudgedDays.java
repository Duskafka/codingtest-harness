package com.duskafka.studybot.ledger;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;

/**
 * 원장 줄이 가리키는 멤버 일의 날짜를 읽는 조회 포트 (S20 원장 조회: 어느 날의 벌금인지 보여 준다, 5.11 '왜 그 금액인지 설명').
 *
 * <p>멤버 일은 progress에 있고 ledger는 progress를 의존하지 않는다 (architecture.md 4.2). 그래서 인터페이스를 ledger에 두고, 둘을 모두 아는
 * judgment가 구현한다. {@code progress.SolveRecordDetails}(S10)와 같은 방식이다.
 */
public interface JudgedDays {

	/** 멤버 일들의 스터디 일. 쿼리 한 번으로 가져온다. 없는 ID는 빠진다. */
	Map<Long, LocalDate> studyDaysOf(Collection<Long> memberDayIds);

}
