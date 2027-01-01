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
 * 꺼낸다(더한 파일 다음 고친 파일, 지운 파일은 뺌, {@link PushEventHandler}). 원본을 이미 비웠거나(14일 R16, 하루 한도
 * {@link StoredPushPayloads}) 모양이 다르면 빈 값이다.
 *
 * <p>커밋 목록이 빈 push를 GitHub에서 보완한 커밋({@link PushCommitSupplement}, S19)은 원본에 없어 빈 값이다. 그러면 다시 분석은 풀이에
 * 저장된 경로 하나로 한다. 지금 파서(버전 1)는 그래도 결과가 같다. 파서가 커밋 메시지나 다른 경로를 쓰게 바뀌면, 보완 결과를 수신함에 남겨
 * 여기서 읽을지 그때 정한다 (사람이 정함 2026-12-21, PR #103 열린 질문 3 "(a)").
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
