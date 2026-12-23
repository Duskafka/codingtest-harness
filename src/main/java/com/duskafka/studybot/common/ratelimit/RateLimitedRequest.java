package com.duskafka.studybot.common.ratelimit;

/** 요청 수를 제한하는 요청 (security.md 9.7 '남용 방지'). 종류마다 따로 센다. */
public enum RateLimitedRequest {

	/** 초대 수락 ({@code POST /api/invitations/{token}/accept}). */
	INVITATION_ACCEPT,

	/** 수동 인증 제출 ({@code POST /api/studies/{id}/self-reports}). 하루 5건(R7)과는 따로다. */
	SELF_REPORT,

	/** 이의 신청 ({@code POST /api/studies/{id}/appeals}). */
	APPEAL

}
