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
	DISCORD_LINK,

	/** 스터디 만들기 ({@code POST /api/studies}). */
	STUDY_CREATE,

	/** 스터디 이름 변경과 방장 넘기기 ({@code PATCH /api/studies/{id}}). 넘길 때마다 기록이 한 줄 남는다 (V25). */
	STUDY_UPDATE,

	/** 규칙 변경 ({@code PUT /api/studies/{id}/rules}). 바꿀 때마다 멤버 수만큼 알림이 생긴다 (5.8 {@code RULE_CHANGED}). */
	RULE_CHANGE,

	/** 납부·보증금·환급 기록 ({@code POST /api/studies/{id}/ledger/entries}). 원장에는 줄을 더하기만 한다 (5.11). */
	LEDGER_ENTRY,

	/** 초대 만들기 ({@code POST /api/studies/{id}/invitations}). */
	INVITATION_CREATE,

	/** 웹 푸시 기기 등록 ({@code POST /api/me/push-subscriptions}). */
	PUSH_SUBSCRIPTION,

	/** 디스코드 채널의 테스트 게시 ({@code POST /api/studies/{id}/channels/discord/test}). 부를 때마다 디스코드에 글을 보낸다. */
	DISCORD_TEST_POST,

	/** 내 레포 목록 조회 ({@code GET /api/me/github/repositories}). App을 설치한 사람이 부르면 GitHub도 부른다. 연결 화면이 자동으로 다시 묻는 것(3초마다)은 다 받는다. */
	GITHUB_REPOSITORIES,

	/** 풀이 레포 선택 ({@code PUT /api/me/linked-repository}). 고른 레포를 찾을 때까지 GitHub를 여러 번 부른다. */
	GITHUB_REPOSITORY_LINK

}
