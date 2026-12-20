package com.duskafka.studybot.github.push;

import com.duskafka.studybot.github.api.CommitFile;
import com.duskafka.studybot.github.api.ComparedCommits;
import com.duskafka.studybot.github.api.GithubApiClient;
import com.duskafka.studybot.github.api.GithubApiRejectedException;
import com.duskafka.studybot.github.api.InstallationTokenCache;
import com.duskafka.studybot.github.webhook.GithubWebhookEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 커밋 목록이 빈 push를 GitHub API로 보완한다 (S19 만들 것 4, 5.3 주의할 것 '{@code commits} 목록은 잘릴 수 있어요'). 사람이 정함 (2026-12-20
 * S19 세션 "compare + 커밋별 조회", "처리 실패로 재시도", "보완 없이 처리 + 경고").
 *
 * <ol>
 * <li>두 커밋 비교({@code compare/{before}...{after}})로 커밋 SHA·메시지를 받는다. 쪽을 나누지 않아
 * {@value GithubApiClient#COMPARE_MAX_COMMITS}개까지다. 전체가 더 많으면 받은 커밋만 넣고 경고 로그를 남긴다.</li>
 * <li>커밋마다 커밋 조회로 바뀐 파일을 받는다. 비교 응답의 커밋별 파일 목록은 문서상 보장되지 않아서다. push payload처럼 더한 경로
 * ({@code added}, 이름을 바꾼 새 경로 {@code renamed}, {@code copied})와 고친 경로({@code modified}, {@code changed})만 넣고 지운
 * 파일({@code removed})은 넣지 않는다.</li>
 * </ol>
 *
 * 결과는 push payload의 {@code commits[]}와 같은 모양({@code id}, {@code message}, {@code added}, {@code modified})의 JSON 배열이다. 처리기가
 * 같은 규칙으로 읽는다 ({@link PushEventHandler}).
 *
 * <p>GitHub가 다시 해도 같은 답으로 거절하면(레포·커밋이 없음 404, 비교할 수 없음 422, 설치 토큰을 받을 수 없음 404·403) {@code null}을 돌려주고
 * 경고 로그와 지표를 남긴다. 그 push는 보완 없이 처리된다. 그 밖의 실패(시간 초과, 5xx, 429)는 그대로 던져 수신함 행이 처리 실패로 남고 다시
 * 시도한다 (S18 백오프). 로그에는 전달 ID·수신함 ID·레포 ID·건수·상태 코드만 남긴다.
 *
 * <p>지표 {@value #METRIC}{@code {result}}: {@code supplemented}(보완함)·{@code rejected}(거절돼 보완하지 못함).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PushCommitSupplement {

	static final String METRIC = "studybot.webhook.push.commits_supplemented";

	private final GithubApiClient github;

	private final InstallationTokenCache tokens;

	private final JsonMapper jsonMapper;

	private final MeterRegistry registry;

	/**
	 * @param fullName 레포 {@code owner/name}
	 * @return push payload의 {@code commits[]} 모양 배열. GitHub가 거절해 보완하지 못하면 {@code null}
	 * @throws com.duskafka.studybot.github.api.GithubApiUnavailableException 일시 장애 (다시 시도할 것)
	 */
	@Nullable JsonNode supplement(GithubWebhookEvent event, long installationId, long repoId, String fullName,
			String before, String after) {
		try {
			String token = this.tokens.tokenFor(installationId);
			ComparedCommits compared = this.github.compare(installationId, token, fullName, before, after);
			if (compared.totalCommits() > compared.commits().size()) {
				log.warn("compare가 커밋을 다 주지 않아 받은 커밋만 넣어요: delivery={}, inbox={}, repo={}, total={}, received={}",
						event.deliveryId(), event.inboxId(), repoId, compared.totalCommits(), compared.commits().size());
			}
			ArrayNode commits = this.jsonMapper.createArrayNode();
			for (ComparedCommits.Commit commit : compared.commits()) {
				List<CommitFile> files = this.github.getCommitFiles(installationId, token, fullName, commit.sha());
				commits.add(commitNode(commit, files));
			}
			count("supplemented");
			log.info("빈 커밋 목록을 compare로 보완했어요: delivery={}, inbox={}, repo={}, commits={}", event.deliveryId(),
					event.inboxId(), repoId, commits.size());
			return commits;
		}
		catch (GithubApiRejectedException ex) {
			count("rejected");
			log.warn("GitHub가 거절해 빈 커밋 목록을 보완하지 못했어요. 보완 없이 처리해요: delivery={}, inbox={}, repo={}, status={}",
					event.deliveryId(), event.inboxId(), repoId, ex.status());
			return null;
		}
	}

	private ObjectNode commitNode(ComparedCommits.Commit commit, List<CommitFile> files) {
		ObjectNode node = this.jsonMapper.createObjectNode();
		node.put("id", commit.sha());
		node.put("message", commit.message());
		ArrayNode added = node.putArray("added");
		ArrayNode modified = node.putArray("modified");
		for (CommitFile file : files) {
			switch (file.status()) {
				case "added", "renamed", "copied" -> added.add(file.filename());
				case "modified", "changed" -> modified.add(file.filename());
				default -> {
					// removed(지운 파일), unchanged: 풀이가 아니다
				}
			}
		}
		return node;
	}

	private void count(String result) {
		Counter.builder(METRIC)
			.description("커밋 목록이 빈 push를 GitHub API로 보완한 결과")
			.tag("result", result)
			.register(this.registry)
			.increment();
	}

}
