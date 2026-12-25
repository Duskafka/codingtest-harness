package com.duskafka.studybot.common.ops;

/** 운영 지표 화면에 보여 주는 숫자 하나 (metrics.md 10.1·10.2, S24 만들 것 1). 이름은 관리자 API의 응답에 그대로 나간다. */
public enum OpsMetricKey {

	/** 활성 스터디 수: 그 주 스터디 일의 판정이 있는 그룹 스터디. */
	ACTIVE_STUDIES,

	/** 주간 활성 사용자: 그 주에 풀이 기록이 있는 사람. 확인 대기도 넣고, 취소·거부된 것(IGNORED)은 뺀다. */
	WEEKLY_ACTIVE_USERS,

	/** 자동 인증 비율: GitHub·복구 풀이 ÷ 전체 풀이. */
	AUTO_SOLVE_RATIO,

	/** 알림 전환율: 마감 전 알림을 받고 그날 성공한 멤버 ÷ 알림 받은 멤버. */
	REMINDER_CONVERSION,

	/** 일일 성공률: 성공 ÷ (성공 + 실패). */
	DAILY_SUCCESS_RATIO,

	/** 기수 완주율: 그 주에 끝난 기수의 끝까지 남은 멤버 ÷ 시작 멤버. */
	SEASON_COMPLETION,

	/** 다음 기수 이어가기율: 그 주에 끝난 기수를 완주하고 이어갈지 질문받는 멤버 가운데 그만하지 않은 멤버 (S27). */
	SEASON_CONTINUATION,

	/** 방장 공유율: 공유 유도를 받은 날 가운데 카카오톡으로 공유한 날 (S29). 공유 결과를 아직 재지 않은 주는 값이 없고 분모만 있다. */
	OWNER_SHARE_RATIO,

	/** 수동 인증 비율: 수동 풀이 ÷ 전체 풀이. */
	SELF_REPORT_RATIO,

	/** 판정 정정률: 정정된 판정 ÷ 전체 판정. */
	JUDGMENT_CORRECTION_RATIO,

	/** 웹훅 처리 지연 p95 (ms). */
	WEBHOOK_DELAY_P95,

	/** 웹훅 누락 복구 건수. */
	WEBHOOK_RECOVERED,

	/** 그 주에 받은 웹훅 가운데 지금 FAILED인 수. */
	INBOX_FAILED,

	/** 그 주에 받은 웹훅 가운데 지금 DEAD인 수. */
	INBOX_DEAD,

	/** 식별 실패율: 처음 기록할 때 확인 대기 ÷ GitHub 풀이. */
	IDENTIFICATION_FAILURE_RATIO,

	/** 판정 배치 소요 시간: 판정한 날이 있던 실행 중 가장 오래 걸린 것 (ms). */
	JUDGMENT_RUN_MAX,

	/** 판정한 스터디 일 수. */
	JUDGED_DAYS,

	/** 그중 따라잡은 날 수. */
	CAUGHT_UP_DAYS,

	/** 알림 발송 성공률: SENT ÷ (SENT + FAILED). */
	NOTIFICATION_SUCCESS_RATIO,

	/** 위 FAILED 가운데 푸시 구독이 없어서 실패한 수. */
	NOTIFICATION_NO_SUBSCRIPTION,

	/** 구독 정리 건수 (404·410). */
	SUBSCRIPTIONS_REMOVED,

	/** 오늘 현황 API p95 (ms). */
	TODAY_API_P95,

	/** 오늘 현황 API 한 번이 부른 SQL 수 중 가장 큰 값. */
	TODAY_API_QUERIES_MAX

}
