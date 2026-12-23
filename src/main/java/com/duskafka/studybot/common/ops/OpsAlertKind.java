package com.duskafka.studybot.common.ops;

/** 운영 채널로 알리는 일 (S24 만들 것 3, infra.md 9.9). 이름은 V20의 {@code ops_alerts_kind_ck}와 같다. */
public enum OpsAlertKind {

	/** 웹훅 수신함 행이 DEAD가 됨 (5.3). */
	INBOX_DEAD,

	/** 누락 복구가 전달을 그만둠 ({@code GAVE_UP}, 5.14). */
	RECOVERY_GAVE_UP,

	/** 판정 배치에 오류가 남 (5.10). */
	JUDGMENT_FAILED,

	/** 판정 시각이 지나도 판정하지 않음 (5.10). */
	JUDGMENT_DELAYED,

	/** 알림 실패율 급증 ({@link FailureSpike}). */
	NOTIFICATION_FAILURES,

	/** 식별 실패율 급증 ({@link FailureSpike}). */
	IDENTIFICATION_FAILURES

}
