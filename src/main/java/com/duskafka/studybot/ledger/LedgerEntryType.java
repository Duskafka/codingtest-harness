package com.duskafka.studybot.ledger;

/**
 * 원장 기록의 종류 (glossary {@code LedgerEntry}, R10, 5.11). 실제 돈은 다루지 않는다 (D6).
 */
public enum LedgerEntryType {

	/** 판정 실패의 벌금. 판정이 넣는다. */
	CHARGE,

	/** 판정 정정(실패 → 성공)으로 되돌린 CHARGE. */
	REVERSAL,

	/** 방장이 적은 납부 (벌금 방식 기수). */
	PAYMENT,

	/** 방장이 적은 받은 보증금 (보증금 방식 기수). */
	DEPOSIT,

	/** 방장이 적은 환급 (보증금 방식 기수). */
	REFUND

}
