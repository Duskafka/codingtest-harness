package com.duskafka.studybot.github.api;

/**
 * GitHub가 다시 해도 같은 답을 줄 거절을 했다 (S19). 레포·커밋·설치가 없음(404·410), 처리할 수 없는 요청(422), 권한 없음(속도 제한이 아닌 403).
 * 일시 장애(5xx, 429, 속도 제한 403, 시간 초과, 연결 실패)와 나누려는 것이다. 빈 커밋 목록 보완은 설치 토큰·비교가 이 예외면 보완 없이
 * 처리하고, 커밋 하나의 조회가 이 예외면 그 커밋만 빼며, 그 밖의 실패면 다시 시도한다 (사람이 정함 2026-12-20 S19 세션 "보완 없이 처리 +
 * 경고", "처리 실패로 재시도", 2026-12-21 "Skip only that commit").
 *
 * <p>{@link GithubApiUnavailableException}을 이어받아, 이 구분이 필요 없는 호출부(S07 레포 목록 등)는 지금처럼 503으로 다룬다.
 */
public class GithubApiRejectedException extends GithubApiUnavailableException {

	private final int status;

	GithubApiRejectedException(int status) {
		this.status = status;
	}

	/** GitHub의 HTTP 상태 코드. */
	public int status() {
		return this.status;
	}

}
