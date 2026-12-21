package com.duskafka.studybot.github.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.github.GithubApiStub;
import com.duskafka.studybot.github.GithubApiStub.ChangedFile;
import com.duskafka.studybot.github.GithubAppTestKeys;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * S19 리뷰 반영 (PR #103 spec-reviewer): {@link GithubApiClient}가 3xx와 다음 쪽 링크를 따라갈 때 설치 토큰을 API 주소 밖으로 보내지 않고,
 * 끝없이 따라가지 않는다. GitHub API는 WireMock({@link GithubApiStub}, {@code http://localhost:<port>})이다. 같은 서버를
 * {@code 127.0.0.1}로 부르면 host가 달라 다른 출처가 되니, 따라갔다면 그 요청이 이 서버에 남는다.
 *
 * @see <a href="https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api#follow-redirects">GitHub
 * 문서 (Follow redirects)</a>
 * @see <a href="https://docs.github.com/en/rest/commits/commits#get-a-commit">GitHub 문서 (Get a commit, 다음 쪽)</a>
 */
class GithubApiClientRedirectTest {

	private static final long INSTALLATION_ID = 1901;

	private static final String TOKEN = "ghs_S19FakeRedirectTestToken";

	private static final String FULL_NAME = "s19-owner/algorithm";

	private static final long REPO_ID = 1_901_000;

	private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

	private static final ChangedFile FILE = ChangedFile.of("백준/Bronze/1000. A＋B/A＋B.java", "added");

	private GithubApiClient client;

	@BeforeEach
	void setUp() {
		GithubApiStub.reset();
		Clock clock = Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC);
		GithubAppJwt jwt = new GithubAppJwt("test-client-id", PemPrivateKeys.parse(GithubAppTestKeys.pkcs1Pem()), clock);
		client = GithubApiClient.create(URI.create(GithubApiStub.baseUrl()), jwt);
	}

	@Test
	@DisplayName("S19 리뷰: 다른 출처로 옮기는 3xx는 따라가지 않는다 (설치 토큰이 API 주소 밖으로 가지 않음)")
	void redirectToAnotherOriginIsNotFollowed() {
		String target = idCommitPath(REPO_ID);
		GithubApiStub.stubRedirectTo(commitPath(), otherOrigin() + target);
		GithubApiStub.stubCommitFilesAt(GithubApiStub.repositoryIdPath(REPO_ID), SHA, FILE);

		assertThatThrownBy(() -> client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA))
			.isInstanceOf(GithubApiUnavailableException.class);
		assertThat(GithubApiStub.repositoryIdRequests()).as("옮길 주소로 보낸 요청").isEmpty();
	}

	@Test
	@DisplayName("S19 리뷰: 다른 출처를 가리키는 다음 쪽 링크는 따라가지 않는다")
	void nextLinkToAnotherOriginIsNotFollowed() {
		GithubApiStub.stubCommitFilesWithNext(commitPath(), SHA, otherOrigin() + idCommitPath(REPO_ID) + "?page=2", FILE);
		GithubApiStub.stubCommitFilesAt(GithubApiStub.repositoryIdPath(REPO_ID), SHA, FILE);

		assertThatThrownBy(() -> client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA))
			.isInstanceOf(GithubApiUnavailableException.class);
		assertThat(GithubApiStub.repositoryIdRequests()).as("다음 쪽으로 보낸 요청").isEmpty();
	}

	@Test
	@DisplayName("S19 리뷰: 3xx는 3번까지 따라가고, 4번째 3xx는 따라가지 않는다")
	void redirectsAreFollowedAtMostThreeTimes() {
		hops(REPO_ID, GithubApiClient.MAX_REDIRECTS);
		assertThat(client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA)).as("3번 옮겨 간 뒤의 응답")
			.containsExactly(new CommitFile(FILE.filename(), FILE.status(), null));

		GithubApiStub.reset();
		hops(REPO_ID, GithubApiClient.MAX_REDIRECTS + 1);
		assertThatThrownBy(() -> client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA))
			.isInstanceOf(GithubApiUnavailableException.class);
		assertThat(GithubApiStub.repositoryIdRequests()).as("처음 요청 뒤 옮겨 간 요청").hasSize(GithubApiClient.MAX_REDIRECTS);
	}

	@Test
	@DisplayName("S19 리뷰: 다음 쪽 링크가 끝나지 않으면 100쪽까지만 읽고 실패로 본다")
	void commitFilePagesStopAtPageLimit() {
		String next = GithubApiStub.baseUrl() + idCommitPath(REPO_ID) + "?page=2";
		GithubApiStub.stubCommitFilesWithNext(commitPath(), SHA, next, FILE);
		GithubApiStub.stubCommitFilesWithNext(idCommitPath(REPO_ID), SHA, next, FILE);

		assertThatThrownBy(() -> client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA))
			.isInstanceOf(GithubApiUnavailableException.class);
		assertThat(GithubApiStub.commitRequests().size() + GithubApiStub.repositoryIdRequests().size())
			.isEqualTo(GithubApiClient.COMMIT_MAX_PAGES);
	}

	@Test
	@DisplayName("S19 리뷰: 옮겨 갈 주소를 읽을 수 없으면 일시 장애로 본다 (다음 쪽 링크와 같게)")
	void malformedLocationIsUnavailable() {
		GithubApiStub.stubRedirectTo(commitPath(), "/repositories/%zz/commits/" + SHA);

		assertThatThrownBy(() -> client.getCommitFiles(INSTALLATION_ID, TOKEN, FULL_NAME, SHA))
			.isInstanceOf(GithubApiUnavailableException.class);
	}

	/** 레포 이름 주소에서 시작해 레포 ID 주소 {@code count}개를 차례로 옮겨 가고, 마지막 주소가 커밋을 준다. */
	private static void hops(long firstRepoId, int count) {
		String from = commitPath();
		for (int i = 0; i < count; i++) {
			String to = idCommitPath(firstRepoId + i);
			GithubApiStub.stubRedirectTo(from, GithubApiStub.baseUrl() + to);
			from = to;
		}
		GithubApiStub.stubCommitFilesAt(GithubApiStub.repositoryIdPath(firstRepoId + count - 1), SHA, FILE);
	}

	private static String commitPath() {
		return GithubApiStub.repoPath(FULL_NAME) + "/commits/" + SHA;
	}

	private static String idCommitPath(long repoId) {
		return GithubApiStub.repositoryIdPath(repoId) + "/commits/" + SHA;
	}

	/** 같은 서버를 다른 host로 부르는 주소 (다른 출처). */
	private static String otherOrigin() {
		return "http://127.0.0.1:" + GithubApiStub.server().port();
	}

}
