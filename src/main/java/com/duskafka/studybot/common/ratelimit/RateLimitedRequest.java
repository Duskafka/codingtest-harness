package com.duskafka.studybot.common.ratelimit;

/** 요청 수를 제한하는 요청 (security.md 9.7 '남용 방지'). 종류마다 따로 센다. */
public enum RateLimitedRequest {

	/** 초대 수락 ({@code POST /api/invitations/{token}/accept}). */
	INVITATION_ACCEPT,

	/** 수동 인증 제출 ({@code POST /api/studies/{id}/self-reports}). 하루 5건(R7)과는 따로다. */
	SELF_REPORT,

	/** 이의 신청 ({@code POST /api/studies/{id}/appeals}). */
	APPEAL,

	/** 디스코드 계정을 잇는 코드 발급 ({@code POST /api/me/discord-link/code}, S30). */
	DISCORD_LINK_CODE,

	/**
	 * 디스코드의 {@code /연결} (S30). 아직 누구인지 모르는 요청이라 우리 사용자가 아니라 <b>디스코드 사용자 ID</b>마다 센다. 코드를 여러 번 넣어 맞혀 보지
	 * 못하게 한다.
	 */
	DISCORD_LINK

}
