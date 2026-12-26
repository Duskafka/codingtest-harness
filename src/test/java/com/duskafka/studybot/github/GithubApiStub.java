package com.duskafka.studybot.github;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.ScenarioMappingBuilder;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * GitHub REST API를 흉내 낸다 (S07, external-systems.md '개발 중에 외부 시스템 다루기'). 테스트는 실제 GitHub에 접속하지 않는다.
 *
 * <ul>
 * <li>설치 토큰 발급 {@code POST /app/installations/{id}/access_tokens} → 201 {@code {token, expires_at}}</li>
 * <li>설치 삭제 {@code DELETE /app/installations/{id}} (App JWT) → 202 (GitHub 문서의 성공 응답, S15 계정 삭제). 실패 상태 코드도 정할 수 있다.</li>
 * <li>설치 레포 목록 {@code GET /installation/repositories} → 200 {@code {total_count, repositories}}. 설치 토큰마다 다른 목록을
 * 돌려줘서, 남의 설치 토큰으로는 내 레포가 보이지 않는다.</li>
 * <li>앱 웹훅 전달 목록 {@code GET /app/hook/deliveries} (App JWT) → 200 전달 배열, 다음 쪽은 {@code Link} 헤더의 {@code cursor}
 * (S19 누락 복구)</li>
 * <li>재전송 요청 {@code POST /app/hook/deliveries/{id}/attempts} (App JWT) → 202 (S19)</li>
 * <li>커밋 비교 {@code GET /repos/{owner}/{repo}/compare/{base}...{head}}와 커밋 조회 {@code GET /repos/{owner}/{repo}/commits/{ref}}
 * (설치 토큰, S19 빈 커밋 목록 보완)</li>
 * </ul>
 * 응답 모양은 GitHub 문서의 예시를 따르고 앱이 읽지 않는 값은 줄였다
 * (<a href="https://docs.github.com/en/rest/apps/webhooks">앱 웹훅</a>,
 * <a href="https://docs.github.com/en/rest/commits/commits">커밋</a>).
 *
 * <p>서버는 JVM에 하나만 띄우고 끄지 않는다 ({@code GithubOAuthStub}과 같은 방식). 앱은
 * {@code studybot.github.app.api-base-url}로 이 주소를 받는다 ({@code GithubAppTestConfiguration}).
 * 토큰은 로그·DB에 남지 않았는지 찾기 쉽게 눈에 띄는 가짜 문자열이다.
 */
public final class GithubApiStub {

	public static final String API_VERSION = "2026-03-10";

	private static final String TOKEN_PREFIX = "ghs_S07FakeInstallationToken_";

	private static final AtomicReference<Runnable> BEFORE_REPOSITORIES_RESPONSE = new AtomicReference<>();

	private static final AtomicReference<Runnable> BEFORE_DELIVERIES_RESPONSE = new AtomicReference<>();

	private static final AtomicReference<Runnable> BEFORE_REDELIVER_RESPONSE = new AtomicReference<>();

	private static final AtomicReference<Runnable> BEFORE_COMPARE_RESPONSE = new AtomicReference<>();

	private static final AtomicReference<Runnable> BEFORE_DELETE_INSTALLATION_RESPONSE = new AtomicReference<>();

	private static final String DELIVERIES_PATH = "/app/hook/deliveries";

	private static final WireMockServer SERVER = new WireMockServer(
			wireMockConfig().dynamicPort().extensions(new RepositoriesResponseHook()));

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private GithubApiStub() {
	}

	public static synchronized WireMockServer server() {
		if (!SERVER.isRunning()) {
			SERVER.start();
		}
		return SERVER;
	}

	public static String baseUrl() {
		return server().baseUrl();
	}

	public static void reset() {
		server().resetAll();
		BEFORE_REPOSITORIES_RESPONSE.set(null);
		BEFORE_DELIVERIES_RESPONSE.set(null);
		BEFORE_REDELIVER_RESPONSE.set(null);
		BEFORE_COMPARE_RESPONSE.set(null);
		BEFORE_DELETE_INSTALLATION_RESPONSE.set(null);
	}

	/** 다음 설치 삭제 응답을 보내기 직전에 한 번 실행한다 (GitHub가 느린 동안 DB 연결을 잡는지 볼 때, S15 후속). WireMock 요청 스레드에서 돈다. */
	public static void beforeNextDeleteInstallationResponse(Runnable action) {
		BEFORE_DELETE_INSTALLATION_RESPONSE.set(action);
	}

	/** 다음 커밋 비교 응답을 보내기 직전에 한 번 실행한다 (GitHub가 느린 동안 수신이 정상인지 볼 때, S19). WireMock 요청 스레드에서 돈다. */
	public static void beforeNextCompareResponse(Runnable action) {
		BEFORE_COMPARE_RESPONSE.set(action);
	}

	/** 다음 전달 목록 응답을 보내기 직전에 한 번 실행한다 (GitHub가 느린 동안 다른 일이 정상인지 볼 때, S19). WireMock 요청 스레드에서 돈다. */
	public static void beforeNextDeliveriesResponse(Runnable action) {
		BEFORE_DELIVERIES_RESPONSE.set(action);
	}

	/** 다음 재전송 요청 응답을 보내기 직전에 한 번 실행한다 (작업 두 번이 겹칠 때, S19). WireMock 요청 스레드에서 돈다. */
	public static void beforeNextRedeliverResponse(Runnable action) {
		BEFORE_REDELIVER_RESPONSE.set(action);
	}

	/**
	 * 다음 레포 목록 응답을 보내기 직전에 한 번 실행한다. 앱이 GitHub 응답을 기다리는 사이에 일어나는 일(웹훅이 설치를 바꿈)을
	 * 시간에 기대지 않고 재현할 때 쓴다. WireMock 요청 스레드에서 돌아서 앱의 트랜잭션과 다른 DB 연결을 쓴다.
	 */
	public static void beforeNextRepositoriesResponse(Runnable action) {
		BEFORE_REPOSITORIES_RESPONSE.set(action);
	}

	/** 이 설치에 발급하는 가짜 토큰. 같은 설치에 다시 발급하면 끝 번호가 바뀐다. */
	public static String tokenFor(long installationId, int issue) {
		return TOKEN_PREFIX + installationId + "_" + issue;
	}

	/** 설치 토큰 발급이 성공한다. 발급마다 {@link #tokenFor(long, int)}의 번호가 1부터 올라간다. */
	public static void stubInstallationToken(long installationId, Instant expiresAt) {
		stubInstallationTokens(installationId, List.of(expiresAt));
	}

	/** 발급할 때마다 차례로 다른 토큰과 만료 시각을 준다. 마지막 것은 그 뒤로도 계속 준다. */
	public static void stubInstallationTokens(long installationId, List<Instant> expiresAts) {
		String scenario = "token-" + installationId;
		for (int i = 0; i < expiresAts.size(); i++) {
			int issue = i + 1;
			ScenarioMappingBuilder mapping = post(urlPathEqualTo(tokenPath(installationId))).inScenario(scenario)
				.whenScenarioStateIs(i == 0 ? Scenario.STARTED : "issued-" + i);
			if (i < expiresAts.size() - 1) {
				mapping = mapping.willSetStateTo("issued-" + issue);
			}
			server().stubFor(mapping.willReturn(aResponse().withStatus(201)
				.withHeader("Content-Type", "application/json; charset=utf-8")
				.withBody(json(Map.of("token", tokenFor(installationId, issue), "expires_at", expiresAts.get(i).toString(),
						"permissions", Map.of("contents", "read", "metadata", "read"), "repository_selection",
						"selected")))));
		}
	}

	/** 설치 토큰 발급이 이 상태 코드로 실패한다 (예: 설치가 정지됐거나 GitHub 장애). */
	public static void stubInstallationTokenFailure(long installationId, int status) {
		server().stubFor(post(urlPathEqualTo(tokenPath(installationId))).willReturn(aResponse().withStatus(status)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody("{\"message\": \"S07 test failure\", \"documentation_url\": \"https://docs.github.com/rest\"}")));
	}

	/**
	 * 이 설치 토큰으로 부른 레포 목록. 요청의 page·per_page와 상관없이 {@code repositories}를 한 페이지로 준다.
	 * 페이지를 나눠 주려면 {@link #stubRepositoriesPage}를 쓴다.
	 */
	public static void stubRepositories(String token, Repo... repositories) {
		server().stubFor(get(urlPathEqualTo("/installation/repositories"))
			.withHeader("Authorization", equalTo("Bearer " + token))
			.willReturn(repositoriesResponse(repositories.length, List.of(repositories))));
	}

	/** 이 설치 토큰으로 부른 레포 목록의 한 페이지 (GitHub의 page는 1부터). */
	public static void stubRepositoriesPage(String token, int page, int totalCount, Repo... repositories) {
		server().stubFor(get(urlPathEqualTo("/installation/repositories"))
			.withHeader("Authorization", equalTo("Bearer " + token))
			.withQueryParam("page", equalTo(Integer.toString(page)))
			.willReturn(repositoriesResponse(totalCount, List.of(repositories))));
	}

	/** 이 설치 토큰으로 부른 레포 목록이 {@code total_count} 없이 온다 (GitHub 스키마에서는 필수인 값이 빠진 망가진 응답). */
	public static void stubRepositoriesWithoutTotalCount(String token, Repo... repositories) {
		server().stubFor(get(urlPathEqualTo("/installation/repositories"))
			.withHeader("Authorization", equalTo("Bearer " + token))
			.willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json; charset=utf-8")
				.withBody(json(Map.of("repository_selection", "selected", "repositories", items(List.of(repositories)))))));
	}

	/** 레포 목록 조회가 이 상태 코드로 실패한다. */
	public static void stubRepositoriesFailure(String token, int status) {
		server().stubFor(get(urlPathEqualTo("/installation/repositories"))
			.withHeader("Authorization", equalTo("Bearer " + token))
			.willReturn(aResponse().withStatus(status)
				.withHeader("Content-Type", "application/json; charset=utf-8")
				.withBody("{\"message\": \"S07 test failure\"}")));
	}

	/** 설치 삭제가 이 상태 코드로 끝난다 (202 삭제, 404 이미 없음, 5xx 장애). 계정 삭제(S15)가 부른다. */
	public static void stubDeleteInstallation(long installationId, int status) {
		ResponseDefinitionBuilder response = aResponse().withStatus(status);
		if (status >= 300) {
			response = response.withHeader("Content-Type", "application/json; charset=utf-8")
				.withBody("{\"message\": \"S15 test response\"}");
		}
		server().stubFor(delete(urlPathEqualTo(installationPath(installationId))).willReturn(response));
	}

	public static List<LoggedRequest> deleteInstallationRequests(long installationId) {
		return server().findAll(deleteRequestedFor(urlPathEqualTo(installationPath(installationId))));
	}

	public static List<LoggedRequest> tokenRequests(long installationId) {
		return server().findAll(postRequestedFor(urlPathEqualTo(tokenPath(installationId))));
	}

	public static List<LoggedRequest> repositoryRequests() {
		return server().findAll(getRequestedFor(urlPathEqualTo("/installation/repositories")));
	}

	/** 전달 목록이 이 전달들 한 쪽뿐이다 (다음 쪽 없음). 넘긴 순서 그대로 준다 (GitHub는 최신부터). */
	public static void stubDeliveries(Delivery... deliveries) {
		stubDeliveriesPage(null, null, deliveries);
	}

	/**
	 * 전달 목록의 한 쪽. {@code cursor}가 {@code null}이면 첫 쪽(요청에 cursor 없음)이다. {@code nextCursor}가 있으면 GitHub처럼
	 * {@code Link} 헤더에 다음 쪽 주소를 싣는다.
	 */
	public static void stubDeliveriesPage(@Nullable String cursor, @Nullable String nextCursor, Delivery... deliveries) {
		ResponseDefinitionBuilder response = aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody(json(deliveryItems(List.of(deliveries))));
		if (nextCursor != null) {
			response = response.withHeader("Link", "<" + baseUrl() + DELIVERIES_PATH + "?per_page=100&cursor=" + nextCursor
					+ ">; rel=\"next\"");
		}
		server().stubFor(get(urlPathEqualTo(DELIVERIES_PATH))
			.withQueryParam("cursor", cursor == null ? absent() : equalTo(cursor))
			.willReturn(response));
	}

	/** 전달 목록 조회가 이 상태 코드로 실패한다. */
	public static void stubDeliveriesFailure(int status) {
		server().stubFor(get(urlPathEqualTo(DELIVERIES_PATH)).willReturn(aResponse().withStatus(status)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody("{\"message\": \"S19 test failure\"}")));
	}

	public static List<LoggedRequest> deliveriesRequests() {
		return server().findAll(getRequestedFor(urlPathEqualTo(DELIVERIES_PATH)));
	}

	/** 이 전달의 재전송 요청이 이 상태 코드로 끝난다 (202 받아들임, 422 거절, 5xx 장애). */
	public static void stubRedeliver(long deliveryId, int status) {
		ResponseDefinitionBuilder response = aResponse().withStatus(status)
			.withHeader("Content-Type", "application/json; charset=utf-8");
		response = status == 202 ? response.withBody("{}") : response.withBody("{\"message\": \"S19 test failure\"}");
		server().stubFor(post(urlPathEqualTo(redeliverPath(deliveryId))).willReturn(response));
	}

	/** 이 전달의 재전송 요청에 GitHub가 응답하지 않고 연결을 끊는다 (응답 없음). */
	public static void stubRedeliverFault(long deliveryId) {
		server().stubFor(post(urlPathEqualTo(redeliverPath(deliveryId)))
			.willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
	}

	public static List<LoggedRequest> redeliverRequests(long deliveryId) {
		return server().findAll(postRequestedFor(urlPathEqualTo(redeliverPath(deliveryId))));
	}

	/** 모든 전달의 재전송 요청. */
	public static List<LoggedRequest> redeliverRequests() {
		return server().findAll(postRequestedFor(urlPathMatching(DELIVERIES_PATH + "/[0-9]+/attempts")));
	}

	/** 두 커밋 비교가 이 커밋들을 준다 (오래된 것부터). {@code totalCommits}가 커밋 수보다 크면 잘린 응답이다. */
	public static void stubCompare(String fullName, String base, String head, int totalCommits,
			List<ComparedCommit> commits) {
		stubCompareAt(repoPath(fullName), base, head, totalCommits, commits);
	}

	/**
	 * {@link #stubCompare}와 같은데 레포 주소를 직접 정한다 ({@link #repoPath} 또는 {@link #repositoryIdPath}). 이름이 바뀐 레포의 옛 이름은
	 * GitHub가 레포 ID 주소로 옮겨 준다 (S19 리뷰 반영).
	 */
	public static void stubCompareAt(String repoPrefix, String base, String head, int totalCommits,
			List<ComparedCommit> commits) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (ComparedCommit commit : commits) {
			items.add(Map.of("sha", commit.sha(), "commit", Map.of("message", commit.message())));
		}
		server().stubFor(get(urlPathEqualTo(repoPrefix + "/compare/" + base + "..." + head))
			.willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json; charset=utf-8")
				.withBody(json(Map.of("status", "ahead", "ahead_by", totalCommits, "behind_by", 0, "total_commits",
						totalCommits, "commits", items, "files", List.of())))));
	}

	/** 레포 이름 주소 {@code /repos/{owner}/{repo}}. */
	public static String repoPath(String fullName) {
		return "/repos/" + fullName;
	}

	/** 레포 ID 주소 {@code /repositories/{id}}. GitHub가 옮겨 주는 주소와 다음 쪽 링크가 이 모양이다. */
	public static String repositoryIdPath(long repoId) {
		return "/repositories/" + repoId;
	}

	/**
	 * 이 주소의 GET이 301로 {@code toPath}(이 서버의 절대 주소)로 옮겨 간다. 이름을 바꾼 레포의 옛 이름으로 부르면 GitHub가 이렇게 답한다 (S19
	 * 리뷰 반영, GitHub 문서 'Follow redirects').
	 */
	public static void stubMovedPermanently(String fromPath, String toPath) {
		String location = baseUrl() + toPath;
		server().stubFor(get(urlPathEqualTo(fromPath)).willReturn(aResponse().withStatus(301)
			.withHeader("Location", location)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody(json(Map.of("message", "Moved Permanently", "url", location, "documentation_url",
					"https://docs.github.com/rest/guides/best-practices-for-using-the-rest-api#follow-redirects")))));
	}

	/**
	 * 이 주소의 GET이 301로 {@code location}을 그대로 싣는다. 다른 출처나 읽을 수 없는 주소로 옮기는 응답을 흉내 낼 때 쓴다 (S19 리뷰 반영).
	 */
	public static void stubRedirectTo(String fromPath, String location) {
		server().stubFor(get(urlPathEqualTo(fromPath)).willReturn(aResponse().withStatus(301)
			.withHeader("Location", location)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody("{\"message\": \"Moved Permanently\"}")));
	}

	/**
	 * 이 주소(쿼리는 보지 않음)의 커밋 조회가 이 파일들과 {@code Link} 헤더의 {@code rel="next"} 주소를 준다. 다음 쪽이 끝나지 않거나 다른
	 * 출처를 가리키는 응답을 흉내 낼 때 쓴다 (S19 리뷰 반영).
	 */
	public static void stubCommitFilesWithNext(String path, String sha, String nextUrl, ChangedFile... files) {
		server().stubFor(get(urlPathEqualTo(path)).willReturn(commitResponse(sha, List.of(files), nextUrl)));
	}

	/** 레포 ID 주소({@link #repositoryIdPath})로 온 GET. */
	public static List<LoggedRequest> repositoryIdRequests() {
		return server().findAll(getRequestedFor(urlPathMatching("/repositories/[0-9]+/.+")));
	}

	/** 두 커밋 비교가 이 상태 코드로 실패한다. */
	public static void stubCompareFailure(String fullName, String base, String head, int status) {
		server().stubFor(get(urlPathEqualTo(comparePath(fullName, base, head))).willReturn(aResponse().withStatus(status)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody("{\"message\": \"S19 test failure\"}")));
	}

	public static List<LoggedRequest> compareRequests() {
		return server().findAll(getRequestedFor(urlPathMatching("/repos/[^/]+/[^/]+/compare/.+")));
	}

	/** 커밋 조회가 이 파일들을 준다. */
	public static void stubCommitFiles(String fullName, String sha, ChangedFile... files) {
		stubCommitFilesAt(repoPath(fullName), sha, files);
	}

	/** {@link #stubCommitFiles}와 같은데 레포 주소를 직접 정한다 ({@link #stubCompareAt}). */
	public static void stubCommitFilesAt(String repoPrefix, String sha, ChangedFile... files) {
		server().stubFor(get(urlPathEqualTo(repoPrefix + "/commits/" + sha)).willReturn(commitResponse(sha,
				List.of(files), null)));
	}

	/**
	 * 바뀐 파일이 많은 커밋: 첫 쪽은 레포 이름 주소로, 다음 쪽부터는 {@code Link} 헤더의 {@code rel="next"}가 가리키는 레포 ID 주소
	 * ({@code ?page=N})로 준다. GitHub는 파일이 300개를 넘으면 나머지를 다음 쪽으로 준다 (3000개까지, S19 리뷰 반영).
	 */
	public static void stubCommitFilesPages(String fullName, long repoId, String sha, List<List<ChangedFile>> pages) {
		for (int i = 0; i < pages.size(); i++) {
			int page = i + 1;
			String next = page < pages.size()
					? baseUrl() + repositoryIdPath(repoId) + "/commits/" + sha + "?page=" + (page + 1) : null;
			if (page == 1) {
				server().stubFor(get(urlPathEqualTo(commitPath(fullName, sha))).withQueryParam("page", absent())
					.willReturn(commitResponse(sha, pages.get(i), next)));
			}
			else {
				server().stubFor(get(urlPathEqualTo(repositoryIdPath(repoId) + "/commits/" + sha))
					.withQueryParam("page", equalTo(String.valueOf(page)))
					.willReturn(commitResponse(sha, pages.get(i), next)));
			}
		}
	}

	private static ResponseDefinitionBuilder commitResponse(String sha, List<ChangedFile> files,
			@Nullable String nextUrl) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (ChangedFile file : files) {
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("sha", "FAKE_BLOB_SHA");
			item.put("filename", file.filename());
			item.put("status", file.status());
			if (file.previousFilename() != null) {
				item.put("previous_filename", file.previousFilename());
			}
			items.add(item);
		}
		ResponseDefinitionBuilder response = aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody(json(Map.of("sha", sha, "commit", Map.of("message", "FAKE"), "files", items)));
		return nextUrl == null ? response : response.withHeader("Link", "<" + nextUrl + ">; rel=\"next\"");
	}

	/**
	 * 두 커밋 비교가 secondary rate limit으로 403이다. {@code retry-after}가 없고 {@code x-ratelimit-remaining}이 0이 아니다. GitHub 문서는
	 * 이때도 1분 넘게 기다렸다 다시 하라고 한다 (S19 리뷰 반영).
	 */
	public static void stubCompareSecondaryRateLimit(String fullName, String base, String head) {
		server().stubFor(get(urlPathEqualTo(comparePath(fullName, base, head))).willReturn(aResponse().withStatus(403)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withHeader("x-ratelimit-limit", "5000")
			.withHeader("x-ratelimit-remaining", "4990")
			.withBody("{\"message\": \"You have exceeded a secondary rate limit. Please wait a few minutes before you try again.\","
					+ " \"documentation_url\": \"https://docs.github.com/rest/overview/rate-limits-for-the-rest-api\"}")));
	}

	/** 커밋 조회가 이 상태 코드로 실패한다. */
	public static void stubCommitFailure(String fullName, String sha, int status) {
		server().stubFor(get(urlPathEqualTo(commitPath(fullName, sha))).willReturn(aResponse().withStatus(status)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody("{\"message\": \"S19 test failure\"}")));
	}

	public static List<LoggedRequest> commitRequests() {
		return server().findAll(getRequestedFor(urlPathMatching("/repos/[^/]+/[^/]+/commits/.+")));
	}

	private static String redeliverPath(long deliveryId) {
		return DELIVERIES_PATH + "/" + deliveryId + "/attempts";
	}

	private static String comparePath(String fullName, String base, String head) {
		return "/repos/" + fullName + "/compare/" + base + "..." + head;
	}

	private static String commitPath(String fullName, String sha) {
		return "/repos/" + fullName + "/commits/" + sha;
	}

	private static List<Map<String, Object>> deliveryItems(List<Delivery> deliveries) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (Delivery delivery : deliveries) {
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("id", delivery.id());
			item.put("guid", delivery.guid());
			item.put("delivered_at", delivery.deliveredAt().toString());
			item.put("redelivery", delivery.redelivery());
			item.put("duration", 0.27);
			item.put("status", delivery.status());
			item.put("status_code", delivery.statusCode());
			item.put("event", delivery.event());
			item.put("action", null);
			item.put("installation_id", 100000001L);
			item.put("repository_id", 200000001L);
			item.put("throttled_at", null);
			items.add(item);
		}
		return items;
	}

	private static String installationPath(long installationId) {
		return "/app/installations/" + installationId;
	}

	private static String tokenPath(long installationId) {
		return "/app/installations/" + installationId + "/access_tokens";
	}

	private static ResponseDefinitionBuilder repositoriesResponse(int totalCount,
			List<Repo> repositories) {
		return aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json; charset=utf-8")
			.withBody(json(Map.of("total_count", totalCount, "repository_selection", "selected", "repositories",
					items(repositories))));
	}

	private static List<Map<String, Object>> items(List<Repo> repositories) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (Repo repo : repositories) {
			String[] ownerAndName = repo.fullName().split("/", 2);
			items.add(Map.of("id", repo.id(), "node_id", "FAKE_NODE_ID", "name", ownerAndName[1], "full_name",
					repo.fullName(), "private", repo.isPrivate(), "default_branch", repo.defaultBranch(), "owner",
					Map.of("login", ownerAndName[0], "id", 100000001L, "type", "User")));
		}
		return items;
	}

	private static String json(Object value) {
		return JSON.writeValueAsString(value);
	}

	/** 응답 직전에 {@link #beforeNextRepositoriesResponse} 등으로 맡긴 일을 한 번 실행한다. */
	static final class RepositoriesResponseHook implements ServeEventListener {

		@Override
		public String getName() {
			return "studybot-repositories-response-hook";
		}

		@Override
		public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
			String url = serveEvent.getRequest().getUrl();
			if (url.startsWith("/installation/repositories")) {
				runOnce(BEFORE_REPOSITORIES_RESPONSE);
			}
			else if (url.startsWith(DELIVERIES_PATH + "/") && url.contains("/attempts")) {
				runOnce(BEFORE_REDELIVER_RESPONSE);
			}
			else if (url.startsWith(DELIVERIES_PATH)) {
				runOnce(BEFORE_DELIVERIES_RESPONSE);
			}
			else if (url.startsWith("/repos/") && url.contains("/compare/")) {
				runOnce(BEFORE_COMPARE_RESPONSE);
			}
			else if (url.startsWith("/app/installations/") && RequestMethod.DELETE.equals(serveEvent.getRequest().getMethod())) {
				runOnce(BEFORE_DELETE_INSTALLATION_RESPONSE);
			}
		}

		private static void runOnce(AtomicReference<Runnable> slot) {
			Runnable action = slot.getAndSet(null);
			if (action != null) {
				action.run();
			}
		}

	}

	/**
	 * 전달 목록의 한 항목. {@code status}는 성공이면 {@code OK}, 실패면 GitHub가 남긴 설명이다 (예: {@code Invalid HTTP Response: 503}).
	 */
	public record Delivery(long id, String guid, Instant deliveredAt, boolean redelivery, String status, int statusCode,
			String event) {

		/** 우리 서버가 받지 못한 첫 전달 (503). */
		public static Delivery failed(long id, String guid, Instant deliveredAt) {
			return new Delivery(id, guid, deliveredAt, false, "Invalid HTTP Response: 503", 503, "push");
		}

		/** 성공한 첫 전달. */
		public static Delivery ok(long id, String guid, Instant deliveredAt) {
			return new Delivery(id, guid, deliveredAt, false, "OK", 202, "push");
		}

		/** 실패한 재전송. */
		public static Delivery failedRedelivery(long id, String guid, Instant deliveredAt) {
			return new Delivery(id, guid, deliveredAt, true, "Invalid HTTP Response: 503", 503, "push");
		}

		/** 성공한 재전송. */
		public static Delivery okRedelivery(long id, String guid, Instant deliveredAt) {
			return new Delivery(id, guid, deliveredAt, true, "OK", 202, "push");
		}

	}

	/** 비교 결과의 커밋. */
	public record ComparedCommit(String sha, String message) {
	}

	/** 커밋이 바꾼 파일. {@code status}는 GitHub 값 그대로 ({@code added}, {@code modified}, {@code removed}, {@code renamed} 등). */
	public record ChangedFile(String filename, String status, @Nullable String previousFilename) {

		public static ChangedFile of(String filename, String status) {
			return new ChangedFile(filename, status, null);
		}

	}

	/** 목록에 넣을 레포. {@code fullName}은 {@code owner/name}. */
	public record Repo(long id, String fullName, String defaultBranch, boolean isPrivate) {

		public static Repo of(long id, String fullName) {
			return new Repo(id, fullName, "main", false);
		}

	}

}
