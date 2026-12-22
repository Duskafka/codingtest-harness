package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.ledger.LedgerEntryType;
import com.duskafka.studybot.study.PenaltyType;

/**
 * 방장이 직접 기록하는 원장 종류 (R10). 벌금(CHARGE)과 정정(REVERSAL)은 판정만 남기니 받지 않는다. 종류마다 받는 기수의 벌금 방식이 하나다:
 * R12의 잔액 공식에 그 종류가 들어가는 방식이다 (사람이 정함, 2026-12-21 S20 세션 "기수의 벌금 방식에 맞는 종류만").
 */
public enum OwnerEntryType {

	/** 납부. */
	PAYMENT(LedgerEntryType.PAYMENT, PenaltyType.FINE),

	/** 보증금 받음. */
	DEPOSIT(LedgerEntryType.DEPOSIT, PenaltyType.DEPOSIT_REFUND),

	/** 환급함. */
	REFUND(LedgerEntryType.REFUND, PenaltyType.DEPOSIT_REFUND);

	private final LedgerEntryType entryType;

	private final PenaltyType penaltyType;

	OwnerEntryType(LedgerEntryType entryType, PenaltyType penaltyType) {
		this.entryType = entryType;
		this.penaltyType = penaltyType;
	}

	public LedgerEntryType entryType() {
		return this.entryType;
	}

	/** 이 벌금 방식의 기수에 기록할 수 있는 종류인지. */
	public boolean fits(PenaltyType seasonPenaltyType) {
		return this.penaltyType == seasonPenaltyType;
	}

}
