package com.duskafka.studybot.verification;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 풀이로 볼 push 하나: 연결 레포의 기본 브랜치에 올라온 커밋들 ({@link GithubSolveRecorder}).
 * 기본 브랜치인지, 연결한 레포인지는 github 모듈이 이미 확인했다.
 *
 * @param userId 연결 레포의 주인. 커밋 작성자가 아니라 연결한 사용자의 풀이로 본다
 * @param repoId GitHub 레포 ID
 * @param inboxId 이 push를 남긴 수신함 행
 * @param receivedAt 풀이 인정 시각. 서버가 웹훅을 받은 시각 = 수신함의 {@code received_at}이다 (R3, D5). 누락 복구가 재전송을 요청해
 * 받은 push면 전달 목록에 남은 원래 전달 시각이다 (R3 예외, S19)
 * @param pathPrefix 연결할 때 지정한 경로 접두사. 비어 있으면 레포 전체다 (사람이 정함, 2026-11-24 S08 세션 "레포 전체로 봄")
 * @param commits 커밋 목록. payload 순서 그대로 (비었던 목록을 compare로 보완했으면 그 순서, S19)
 * @param recovered 누락 복구가 재전송을 요청해 받은 push인지. 풀이 기록의 출처가 {@code RECOVERY}가 된다 (R3, S19)
 */
public record GithubPush(long userId, long repoId, long inboxId, Instant receivedAt, @Nullable String pathPrefix,
		List<GithubCommit> commits, boolean recovered) {

	public GithubPush {
		Objects.requireNonNull(receivedAt, "receivedAt");
		commits = List.copyOf(commits);
	}

	/** 받은 시각으로 인정하는 보통 push. */
	public GithubPush(long userId, long repoId, long inboxId, Instant receivedAt, @Nullable String pathPrefix,
			List<GithubCommit> commits) {
		this(userId, repoId, inboxId, receivedAt, pathPrefix, commits, false);
	}

}
