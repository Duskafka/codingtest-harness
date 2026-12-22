package com.duskafka.studybot.judgment;

/**
 * 판정 결과 (glossary {@code MemberDay}). 값은 progress의 {@code JudgmentResult}와 같다. appeal은 progress를 의존하지 않아서
 * (architecture.md 4.2) judgment가 자기 타입으로 돌려준다 (S22).
 */
public enum JudgedOutcome {

	/** 성공. */
	SUCCESS,

	/** 실패. */
	FAIL,

	/** 면제 (쉬는 날). */
	EXEMPT_REST,

	/** 면제 (면제권). */
	EXEMPT_TICKET

}
