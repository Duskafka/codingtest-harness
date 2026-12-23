package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.ConflictException;

/**
 * 닫기를 예약했거나 닫힌 스터디에서 할 수 없는 일의 409 (S23, R14, 사람이 정함 2026-12-23 S23 세션). study와 progress가 같은 {@code code}와
 * 문장을 쓴다.
 */
public final class StudyClosingErrors {

	/** 닫힌 스터디(닫히는 날이 끝난 뒤 포함)에서 할 수 없는 일의 {@code code}. */
	public static final String STUDY_CLOSED = "STUDY_CLOSED";

	/** 닫히는 날이 아직 끝나지 않은 스터디에서 할 수 없는 일의 {@code code}. 예약을 취소하면 할 수 있다. */
	public static final String STUDY_CLOSING = "STUDY_CLOSING";

	static final String CLOSED_DETAIL = "닫힌 스터디라 할 수 없어요.";

	static final String CLOSING_DETAIL = "오늘까지 하고 닫히는 스터디라 할 수 없어요.";

	private StudyClosingErrors() {
	}

	public static ConflictException closed() {
		return new ConflictException(STUDY_CLOSED, CLOSED_DETAIL);
	}

	public static ConflictException closing() {
		return new ConflictException(STUDY_CLOSING, CLOSING_DETAIL);
	}

}
