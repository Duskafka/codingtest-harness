package com.duskafka.studybot.github.push;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.verification.CommitContents;
import com.duskafka.studybot.verification.GithubCommit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 수신함의 push 원본에서 커밋 하나를 찾는다 (확인 대기 다시 분석, S15, {@link CommitContents}). 메시지와 경로는 push 처리 때와 같은 방법으로
 * 꺼낸다(더한 파일 다음 고친 파일, 지운 파일은 뺌, {@link PushEventHandler}). 원본을 이미 지웠거나(14일, R16) 모양이 다르면 빈 값이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class InboxCommitContents implements CommitContents {

	private final WebhookInboxRepository inboxRepository;

	private final JsonMapper jsonMapper;

	@Override
	@Transactional(readOnly = true)
	public Optional<GithubCommit> find(long inboxId, String commitSha) {
		Optional<String> payloadJson = this.inboxRepository.findPayload(inboxId);
		if (payloadJson.isEmpty()) {
			return Optional.empty();
		}
		PushPayload payload;
		try {
			payload = this.jsonMapper.readValue(payloadJson.get(), PushPayload.class);
		}
		catch (JacksonException ex) {
			// 메시지에 payload 값이 섞일 수 있어 원인은 남기지 않는다.
			log.warn("수신함 원본을 push로 읽지 못했어요: inbox={}", inboxId);
			return Optional.empty();
		}
		if (payload.commits() == null) {
			return Optional.empty();
		}
		return payload.commits()
			.stream()
			.filter(commit -> commit != null && commitSha.equals(commit.id()))
			.findFirst()
			.map(commit -> new GithubCommit(commitSha, commit.message() != null ? commit.message() : "",
					PushEventHandler.changedPaths(commit)));
	}

}
