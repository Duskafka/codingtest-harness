package com.duskafka.studybot.auth;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 커밋 뒤 할 일의 결과. {@code DELETE /api/me} 응답에 {@code target}을 키로 담긴다.
 *
 * @param target 응답의 키 (예: {@code githubApp})
 * @param result 결과 이름 (예: {@code REMOVED})
 * @param manualRemovalUrl 사용자가 직접 정리해야 할 때 안내할 주소. 아니면 {@code null}
 */
public record AccountDeletionFollowUpResult(String target, String result, @Nullable String manualRemovalUrl) {

	public AccountDeletionFollowUpResult {
		Objects.requireNonNull(target, "target");
		Objects.requireNonNull(result, "result");
	}

}
