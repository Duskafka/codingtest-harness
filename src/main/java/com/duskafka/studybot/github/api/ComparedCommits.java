package com.duskafka.studybot.github.api;

import java.util.List;

/**
 * 두 커밋 비교 결과 중 커밋 목록 ({@code GET /repos/{owner}/{repo}/compare/{base}...{head}}, S19).
 *
 * @param totalCommits 비교 범위의 전체 커밋 수. 쪽을 나누지 않으면 {@code commits}는 {@value GithubApiClient#COMPARE_MAX_COMMITS}개까지라
 * 이보다 적을 수 있다
 * @param commits 커밋 (오래된 것부터)
 */
public record ComparedCommits(int totalCommits, List<Commit> commits) {

	public ComparedCommits {
		commits = List.copyOf(commits);
	}

	/**
	 * @param sha 커밋 SHA
	 * @param message 커밋 메시지
	 */
	public record Commit(String sha, String message) {
	}

}
