package com.duskafka.studybot.github.push;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.github.persistence.LinkedRepository;
import com.duskafka.studybot.github.persistence.LinkedRepositoryRepository;
import com.duskafka.studybot.github.webhook.GithubEvent;
import com.duskafka.studybot.github.webhook.GithubEventHandler;
import com.duskafka.studybot.github.webhook.GithubWebhookEvent;
import com.duskafka.studybot.github.webhook.WebhookHandlingException;
import com.duskafka.studybot.verification.GithubCommit;
import com.duskafka.studybot.verification.GithubPush;
import com.duskafka.studybot.verification.GithubSolveRecorder;
import com.duskafka.studybot.verification.RecordedSolves;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code push} 웹훅 처리기 (5.3 'push 처리 순서', S08 만들 것 1). 처리({@link #handle})에서는 GitHub API를 부르지 않는다.
 *
 * <ol>
 * <li>ref를 지운 push면 IGNORED.</li>
 * <li>{@code repository.id}로 활성 연결 레포를 찾는다. 없으면 IGNORED (설치는 했지만 고르지 않은 레포, 정지·끊긴 연결).</li>
 * <li>ref가 연결 레포의 기본 브랜치({@code refs/heads/} + {@code default_branch})가 아니면 IGNORED. 기본 브랜치는 연결 레포에
 * 남은 값으로 본다 (스펙 그대로, PR 열린 질문).</li>
 * <li>커밋마다 SHA·메시지·추가·수정 경로만 꺼내 verification에 넘긴다 ({@link GithubSolveRecorder}). 풀이 기록이 하나도 안 생겨도
 * (README만 고침, 다시 받은 push) 처리한 것이라 PROCESSED다.</li>
 * <li>무시한 push의 원본은 비우고, 처리한 push의 원본은 사람마다 하루 한도까지만 남긴다 ({@link StoredPushPayloads}, S18 후속).</li>
 * </ol>
 *
 * <p><b>빈 커밋 목록 보완 (S19 만들 것 4):</b> 커밋 목록이 비었는데 {@code before}와 {@code after}가 다르면 목록이 잘렸을 수 있다. 워커가
 * 처리 트랜잭션 밖에서 부르는 준비 단계({@link #prepare})가 GitHub API로 커밋을 받아 이벤트에 붙이고({@link PushCommitSupplement}),
 * 처리는 그 커밋을 payload의 커밋과 같은 규칙으로 넣는다. 수신(10초 응답 제한 [S33])과는 상관없다. 레포는 payload의
 * {@code repository.full_name}(없으면 연결 레포에 남은 이름)으로 부른다. 그사이 이름이 바뀌었으면 GitHub가 옮겨 주는 주소를 따라간다
 * ({@link com.duskafka.studybot.github.api.GithubApiClient}). {@code before}가 0으로 채운 SHA(브랜치를 새로 만듦)면 비교할 기준이
 * 없어 보완하지 않는다 (PR 판단 기록).
 *
 * <p><b>준비와 처리가 같은 연결을 보는지 (S19 리뷰 반영):</b> 준비는 잠그기 전에, 처리는 수신함 행을 잠근 뒤에 연결 레포를 읽는다. 그 사이 레포가
 * 다른 사람에게 연결되거나 기본 브랜치가 바뀌거나, 준비가 행 상태를 보고 건너뛰었을 수 있다 (관리자 재처리와 워커가 겹침). 그래서 준비 결과에
 * 어느 연결(연결 ID·설치 ID·기본 브랜치)로 준비했는지 남기고, 처리는 지금 연결로 보완이 필요한데 준비 결과가 없거나 다른 연결의 것이면 커밋 없이
 * 끝내지 않고 처리 실패로 알린다. 수신함 행은 FAILED로 남고 다음 시도에서 지금 연결로 다시 준비한다. 앞 연결의 설치 권한으로 받은 커밋을 다음
 * 사람의 풀이로 남기지 않는다.
 *
 * <p>인정 시각은 이벤트의 인정 시각이다. 보통은 받은 시각이고, 누락 복구가 요청한 재전송이면 원래 전달 시각과 출처 {@code RECOVERY}다 (R3,
 * S19 만들 것 2). 로그에는 전달 ID·수신함 ID·레포 ID·건수만 남기고 경로·메시지는 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PushEventHandler implements GithubEventHandler {

	private static final String BRANCH_REF_PREFIX = "refs/heads/";

	private static final String ZERO_SHA = "0".repeat(40);

	/** 준비 결과의 키: 준비한 연결 ID, 설치 ID, 기본 브랜치, 받은 커밋(거절됐으면 없음). */
	private static final String LINK_ID = "linkId";

	private static final String INSTALLATION_ID = "installationId";

	private static final String DEFAULT_BRANCH = "defaultBranch";

	private static final String COMMITS = "commits";

	private final JsonMapper jsonMapper;

	private final LinkedRepositoryRepository linkedRepositories;

	private final GithubSolveRecorder solveRecorder;

	private final UserDirectory userDirectory;

	private final PushCommitSupplement commitSupplement;

	private final StoredPushPayloads storedPayloads;

	@Override
	public GithubEvent event() {
		return GithubEvent.PUSH;
	}

	/**
	 * 커밋 목록이 빈 push를 보완한다 (머리말). 보완할 push가 아니면 {@code null}이다. 결과에는 어느 연결로 준비했는지와 받은 커밋을 담는다.
	 * 설치 토큰이나 비교를 GitHub가 거절했으면 커밋 없이 담는다 (보완 없이 처리). 커밋 하나의 조회만 거절됐으면 그 커밋만 빼고 담는다
	 * ({@link PushCommitSupplement}). 일시 장애는 던진다 (처리 실패로 다시 시도).
	 */
	@Override
	public @Nullable JsonNode prepare(GithubWebhookEvent event) {
		PushPayload payload = read(event);
		if (Boolean.TRUE.equals(payload.deleted()) || !mayBeTruncated(payload)) {
			return null;
		}
		long repoId = repoId(payload);
		Optional<LinkedRepository> found = linkedRepositories.findActiveByRepoId(repoId);
		if (found.isEmpty() || !(BRANCH_REF_PREFIX + found.get().getDefaultBranch()).equals(payload.ref())) {
			return null;
		}
		LinkedRepository repo = found.get();
		String fullName = Objects.requireNonNull(payload.repository()).fullName();
		@Nullable JsonNode commits = commitSupplement.supplement(event, repo.getInstallationId(), repoId,
				fullName != null && !fullName.isBlank() ? fullName : repo.getFullName(),
				Objects.requireNonNull(payload.before()), Objects.requireNonNull(payload.after()));
		ObjectNode prepared = jsonMapper.createObjectNode();
		prepared.put(LINK_ID, Objects.requireNonNull(repo.getId()));
		prepared.put(INSTALLATION_ID, repo.getInstallationId());
		prepared.put(DEFAULT_BRANCH, repo.getDefaultBranch());
		if (commits != null) {
			prepared.set(COMMITS, commits);
		}
		return prepared;
	}

	/**
	 * 커밋 목록이 잘렸을 수 있는 push인지: 커밋 목록이 비었는데 {@code before}와 {@code after}가 다르고 둘 다 0으로 채운 SHA가 아니다 (머리말,
	 * 5.3 주의할 것).
	 */
	private static boolean mayBeTruncated(PushPayload payload) {
		String before = payload.before();
		String after = payload.after();
		return (payload.commits() == null || payload.commits().isEmpty()) && before != null && after != null
				&& !before.equals(after) && !ZERO_SHA.equals(before) && !ZERO_SHA.equals(after);
	}

	@Override
	public HandlingResult handle(GithubWebhookEvent event) {
		PushPayload payload = read(event);
		if (Boolean.TRUE.equals(payload.deleted())) {
			return ignore(event, payload, "ref를 지움");
		}
		long repoId = repoId(payload);
		Optional<LinkedRepository> found = linkedRepositories.findActiveByRepoId(repoId);
		if (found.isEmpty()) {
			return ignore(event, payload, "활성 연결이 없음");
		}
		LinkedRepository repo = found.get();
		if (!(BRANCH_REF_PREFIX + repo.getDefaultBranch()).equals(payload.ref())) {
			return ignore(event, payload, "기본 브랜치가 아님");
		}
		if (!userDirectory.holdActive(repo.getUserId())) {
			// 계정 삭제와 겹쳤다: 삭제가 사용자 행을 잠근 동안 기다렸다가, 삭제가 커밋된 것을 봤다. 연결 행은 삭제 전 상태로 읽혔지만 풀이 기록을
			// 남기지 않는다 (S15, 결정 제안서 011 '잠금'). 삭제보다 먼저 이 트랜잭션이 잡았으면 삭제가 기다렸다가 이 풀이 기록까지 지운다.
			return ignore(event, payload, "탈퇴한 사용자");
		}
		List<GithubCommit> commits = commits(mayBeTruncated(payload) ? supplemented(event, repo) : payload.commits());
		RecordedSolves recorded = solveRecorder.record(new GithubPush(repo.getUserId(), repoId, event.inboxId(),
				event.recognizedAt(), repo.getPathPrefix(), commits, event.recovered()));
		storedPayloads.keepWithinDailyLimit(repo.getUserId(), event.inboxId());
		log.info("push를 풀이 기록으로 남겼어요: inbox={}, repo={}, commits={}, confirmed={}, pending={}, recovered={}",
				event.inboxId(), repoId, commits.size(), recorded.confirmed(), recorded.pending(), event.recovered());
		return HandlingResult.PROCESSED;
	}

	/** 무시하고 원본을 비운다 ({@link StoredPushPayloads}). 원본이 없어도 왜 인증되지 않았는지 볼 수 있게 까닭과 레포 ID를 로그에 남긴다 (S18 후속). */
	private HandlingResult ignore(GithubWebhookEvent event, PushPayload payload, String reason) {
		log.info("push를 무시했어요: inbox={}, repo={}, reason={}", event.inboxId(),
				payload.repository() != null ? payload.repository().id() : null, reason);
		storedPayloads.discard(event.inboxId());
		return HandlingResult.IGNORED;
	}

	/**
	 * 준비 단계가 붙인 커밋 ({@link PushCommitSupplement}가 만든 payload {@code commits[]} 모양). GitHub가 거절해 보완하지 못했으면 빈
	 * 목록이다. 준비 결과가 없거나 지금 연결로 준비한 것이 아니면 처리 실패로 알린다 (머리말).
	 */
	private List<PushPayload.Commit> supplemented(GithubWebhookEvent event, LinkedRepository repo) {
		JsonNode prepared = event.supplement();
		if (prepared == null || !prepared.path(LINK_ID).canConvertToLong()
				|| prepared.path(LINK_ID).asLong() != Objects.requireNonNull(repo.getId())
				|| prepared.path(INSTALLATION_ID).asLong() != repo.getInstallationId()
				|| !repo.getDefaultBranch().equals(prepared.path(DEFAULT_BRANCH).asString(""))) {
			log.info("빈 커밋 목록을 지금 연결로 보완하지 않아 다시 시도해요: inbox={}, repo={}, prepared={}", event.inboxId(),
					repo.getRepoId(), prepared != null);
			throw new WebhookHandlingException("빈 커밋 목록을 보완한 뒤 레포 연결이 바뀌었거나 보완하지 않아 다시 시도해요");
		}
		JsonNode commits = prepared.get(COMMITS);
		if (commits == null) {
			return List.of();
		}
		try {
			return List.of(jsonMapper.treeToValue(commits, PushPayload.Commit[].class));
		}
		catch (JacksonException ex) {
			throw new WebhookHandlingException("보완한 커밋 목록의 모양이 예상과 달라요");
		}
	}

	private PushPayload read(GithubWebhookEvent event) {
		try {
			return jsonMapper.treeToValue(event.payload(), PushPayload.class);
		}
		catch (JacksonException ex) {
			// 메시지에 payload 값이 섞일 수 있어 원인은 붙이지 않는다 (last_error·로그에 개인정보를 남기지 않게).
			throw new WebhookHandlingException("push 웹훅 본문의 모양이 예상과 달라요");
		}
	}

	private static long repoId(PushPayload payload) {
		if (payload.repository() == null || payload.repository().id() == null) {
			throw new WebhookHandlingException("push 웹훅에 repository.id가 없어요");
		}
		return payload.repository().id();
	}

	private static List<GithubCommit> commits(@Nullable List<PushPayload.Commit> values) {
		if (values == null) {
			return List.of();
		}
		List<GithubCommit> commits = new ArrayList<>(values.size());
		for (PushPayload.Commit commit : values) {
			if (commit == null || commit.id() == null || commit.id().isBlank()) {
				throw new WebhookHandlingException("push 웹훅의 커밋에 id가 없어요");
			}
			commits.add(new GithubCommit(commit.id(), commit.message() != null ? commit.message() : "",
					changedPaths(commit)));
		}
		return commits;
	}

	/** 더한 파일 다음 고친 파일. 같은 경로는 한 번만. 지운 파일은 풀이가 아니라서 넣지 않는다 (5.3 'push 처리 순서' 3). */
	static List<String> changedPaths(PushPayload.Commit commit) {
		Set<String> paths = new LinkedHashSet<>();
		addAll(paths, commit.added());
		addAll(paths, commit.modified());
		return List.copyOf(paths);
	}

	private static void addAll(Set<String> paths, @Nullable List<String> values) {
		if (values == null) {
			return;
		}
		for (String value : values) {
			if (value != null && !value.isEmpty()) {
				paths.add(value);
			}
		}
	}

}
