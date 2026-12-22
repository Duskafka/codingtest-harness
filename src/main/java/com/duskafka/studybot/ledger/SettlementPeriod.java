package com.duskafka.studybot.ledger;

/** 정산 기간의 종류 (glossary {@code Settlement}, data-model.md 4.3 {@code settlements.period_type}). */
public enum SettlementPeriod {

	/** 주간: 월요일 09:00에 앞 주 월~일을 다룬다 (5.11). */
	WEEK,

	/** 기수: 정산이 확정될 때 그 기수를 다룬다 (R13). */
	SEASON

}
