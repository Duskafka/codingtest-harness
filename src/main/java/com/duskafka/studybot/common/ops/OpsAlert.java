package com.duskafka.studybot.common.ops;

import java.util.Objects;

/**
 * 운영 채널로 보낼 알림 하나.
 *
 * @param kind 종류
 * @param dedupeKey 같은 일을 두 번 알리지 않게 하는 키. 종류 이름은 {@link #of}가 앞에 붙인다
 * @param message 채널에 보낼 한 줄 ({@value #MAX_MESSAGE}자까지 자름). 행 ID·GUID·스터디 ID·날짜만 담는다. 이름과 오류 원문은 넣지 않는다
 * (S24 PR 판단 기록)
 */
public record OpsAlert(OpsAlertKind kind, String dedupeKey, String message) {

	/** 한 줄의 최대 길이 (V20 {@code ops_alerts_message_ck}). */
	public static final int MAX_MESSAGE = 200;

	public OpsAlert {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(dedupeKey, "dedupeKey");
		Objects.requireNonNull(message, "message");
		if (message.length() > MAX_MESSAGE) {
			message = message.substring(0, MAX_MESSAGE - 1) + "…";
		}
	}

	/** @param subject 이 종류 안에서 무엇에 대한 알림인지 (예: 수신함 행 ID, 전달 GUID, 스터디·날짜) */
	public static OpsAlert of(OpsAlertKind kind, String subject, String message) {
		return new OpsAlert(kind, kind.name() + ":" + subject, message);
	}

}
