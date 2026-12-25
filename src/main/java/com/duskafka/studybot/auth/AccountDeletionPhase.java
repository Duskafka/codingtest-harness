package com.duskafka.studybot.auth;

/**
 * 계정 삭제(5.16)의 단계. 이 순서대로 한 트랜잭션에서 지운다 (결정 제안서 011). 순서는 FK가 정한다: 센 풀이({@code study_day_solves})와
 * 수동 인증({@code self_reports})이 풀이 기록을 가리키고, 연결 레포가 설치 행을 가리킨다. 탈퇴(멤버십)를 맨 앞에 두어 방장인 스터디가 있으면
 * 아무것도 지우기 전에 거절한다.
 *
 * <p>단계마다 참여자({@link AccountDeletionParticipant})가 정확히 하나여야 앱이 뜬다.
 */
public enum AccountDeletionPhase {

	/** study: 모든 스터디 탈퇴. 방장인 스터디가 있으면 거절 (R14, 5.16). */
	MEMBERSHIPS,

	/**
	 * appeal: 이 사용자의 이의에서 사유·증거 링크 삭제, 열린 이의 닫기, 지워질 수동 인증과의 연결 끊기. 행과 결정 시각은 남긴다 (9.8, S22).
	 * 수동 인증({@code self_reports})을 가리키므로(FK) {@link #SOLVES}보다 먼저다.
	 */
	APPEALS,

	/** progress: 센 풀이({@code study_day_solves}) 삭제. 멤버 일(판정)은 남긴다. */
	STUDY_DAYS,

	/** verification: 수동 인증과 풀이 기록 삭제. */
	SOLVES,

	/** notification: 푸시 구독 삭제. 알림 기록은 남긴다 (지표, data-model '알림 테이블'). */
	NOTIFICATIONS,

	/** discord: 디스코드 연결(디스코드 사용자 ID)과 아직 쓰지 않은 연결 코드 삭제 (사람이 정함 2026-12-25, S30). */
	DISCORD,

	/** ledger: 당사자의 원장 줄에 방장이 쓴 메모 삭제. 줄과 금액은 남긴다 (사람이 정함 2026-12-22, S20). */
	LEDGER,

	/** github: 연결 레포와 GitHub App 설치 행 삭제, 커밋 뒤 GitHub 쪽 설치 삭제. */
	GITHUB

}
