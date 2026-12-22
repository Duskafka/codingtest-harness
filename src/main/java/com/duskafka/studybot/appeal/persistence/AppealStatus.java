package com.duskafka.studybot.appeal.persistence;

/** 이의 상태 (glossary {@code Appeal}). */
public enum AppealStatus {

	/** 결정을 기다림. */
	OPEN,

	/** 방장이 인정함. */
	ACCEPTED,

	/** 방장이 기각함. */
	REJECTED,

	/** 결정 없이 닫힘: 신청하고 7일이 지났거나, 신청자나 대상 멤버가 계정을 삭제함. */
	EXPIRED

}
