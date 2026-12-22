package com.duskafka.studybot.appeal.persistence;

/** 이의 종류 (glossary {@code Appeal}, data-model 4.3 {@code appeals}). */
public enum AppealType {

	/** 본인 판정 정정 요청. */
	JUDGMENT,

	/** 다른 멤버의 수동 인증에 대한 반대. */
	SELF_REPORT_OBJECTION

}
