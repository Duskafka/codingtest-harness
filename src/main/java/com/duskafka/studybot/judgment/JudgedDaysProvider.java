package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.JudgedDays;
import com.duskafka.studybot.progress.MemberDayJudgments;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * ledger의 조회 포트({@link JudgedDays})를 멤버 일로 구현한다 (S20 원장 조회). 의존 방향은 judgment → ledger·progress 그대로다
 * (architecture.md 4.2).
 */
@Component
@RequiredArgsConstructor
class JudgedDaysProvider implements JudgedDays {

	private final MemberDayJudgments memberDays;

	@Override
	public Map<Long, LocalDate> studyDaysOf(Collection<Long> memberDayIds) {
		return this.memberDays.studyDaysOf(memberDayIds);
	}

}
