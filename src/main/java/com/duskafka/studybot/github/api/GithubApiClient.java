package com.duskafka.studybot.github.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * GitHub REST API 클라이언트 (S07 만들 것 4). 쓰는 엔드포인트:
 *
 * <ul>
 * <li>설치 토큰 발급 {@code POST /app/installations/{id}/access_tokens} (App JWT로 인증, 201)
 * <a href="https://docs.github.com/en/rest/apps/apps#create-an-installation-access-token-for-an-app">GitHub 문서</a></li>
 * <li>설치 레포 목록 {@code GET /installation/repositories} (설치 토큰으로 인증, {@code per_page} 최대 100)
 * <a href="https://docs.github.com/en/rest/apps/installations#list-repositories-accessible-to-the-app-installation">GitHub 문서</a></li>
 * <li>설치 삭제 {@code DELETE /app/installations/{id}} (App JWT, S15)</li>
 * <li>앱 웹훅 전달 목록 {@code GET /app/hook/deliveries}, 재전송 {@code POST /app/hook/deliveries/{id}/attempts} (App JWT만 됨, S19
 * 누락 복구) <a href="https://docs.github.com/en/rest/apps/webhooks">GitHub 문서</a></li>
 * <li>두 커밋 비교 {@code GET /repos/{owner}/{repo}/compare/{base}...{head}}, 커밋 하나 {@code GET /repos/{owner}/{repo}/commits/{ref}}
 * (설치 토큰, S19 빈 커밋 목록 보완) <a href="https://docs.github.com/en/rest/commits/commits">GitHub 문서</a></li>
 * </ul>
 *
 * 연결 3초·응답 10초 시간 제한을 둔다 (architecture.md 6장 ⑥). 실패는 {@link GithubApiUnavailableException}(503)으로 바꾼다. 다시 해도
 * 같은 답일 거절(없음·처리 불가·속도 제한이 아닌 권한 없음)은 그 하위 예외 {@link GithubApiRejectedException}이다 (S19).
 * 로그에는 설치 ID와 상태 코드만 남긴다. 토큰·JWT·응답 본문은 남기지 않는다.
 *
 * <p>HTTP 클라이언트는 3xx를 스스로 따라가지 않는다. 커밋 비교·커밋 조회는 GitHub 문서대로 3xx의 {@code location}을 따라간다 (레포 이름이
 * 바뀌면 옛 이름 주소가 301로 옮겨 간다, S19 리뷰 반영). 옮겨 갈 주소와 다음 쪽 주소는 API 주소와 출처(scheme·host·port)가 같을 때만
 * 따라가 설치 토큰이 다른 곳으로 가지 않게 한다.
 * <a href="https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api#follow-redirects">GitHub
 * 문서 (Follow redirects)</a>
 */
@Slf4j
public class GithubApiClient {

	/** GitHub가 권하는 API 버전 헤더 값 (문서 예시, 2026-11 확인). */
	static final String API_VERSION = "2026-03-10";

	static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

	/** GitHub {@code per_page} 최대값. */
	public static final int MAX_PER_PAGE = 100;

	/** 쪽을 나누지 않은 비교 응답의 커밋 수 상한 (GitHub 문서 "limited to 250 commits"). */
	public static final int COMPARE_MAX_COMMITS = 250;

	/**
	 * 커밋 조회가 주는 바뀐 파일 수 상한 (GitHub 문서 "up to a limit of 3000 files"). 이만큼 받으면 더 있어도 GitHub가 주지 않으니 받은 쪽이
	 * 잘렸을 수 있다고 본다 (S19 리뷰 반영).
	 */
	public static final int COMMIT_MAX_FILES = 3000;

	/** 커밋 조회의 쪽 수 상한. 쪽 크기는 문서에 없어(실제로는 300개) 가장 작은 기본 크기 30개로 3000개를 나눈 값으로 둔다. */
	static final int COMMIT_MAX_PAGES = 100;

	/** 3xx를 따라가는 횟수 상한. */
	static final int MAX_REDIRECTS = 3;

	/** 4xx·5xx를 {@link RestClientResponseException}으로 바꾼다 ({@code retrieve()}와 같은 규칙). */
	private static final DefaultResponseErrorHandler ERROR_HANDLER = new DefaultResponseErrorHandler();

	/** {@code Link} 헤더의 다음 쪽 주소. */
	private static final Pattern NEXT_LINK = Pattern.compile("<([^>]*)>\\s*;\\s*rel=\"next\"");

	/** 설치 ID가 없는 호출(App 단위)의 로그 값. */
	private static final long NO_INSTALLATION = 0L;

	private final RestClient rest;

	private final GithubAppJwt jwt;

	private final URI baseUrl;

	GithubApiClient(RestClient rest, GithubAppJwt jwt, URI baseUrl) {
		this.rest = rest;
		this.jwt = jwt;
		this.baseUrl = baseUrl;
	}

	public static GithubApiClient create(URI baseUrl, GithubAppJwt jwt) {
		HttpClient http = HttpClient.newBuilder()
			.connectTimeout(CONNECT_TIMEOUT)
			.followRedirects(HttpClient.Redirect.NEVER)
			.proxy(ProxySelector.getDefault())
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(http);
		requestFactory.setReadTimeout(READ_TIMEOUT);
		RestClient rest = RestClient.builder()
			.baseUrl(baseUrl.toString())
			.requestFactory(requestFactory)
			.defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
			.defaultHeader("X-GitHub-Api-Version", API_VERSION)
			.defaultHeader(HttpHeaders.USER_AGENT, "studybot")
			.build();
		return new GithubApiClient(rest, jwt, baseUrl);
	}

	/** 설치 토큰을 새로 발급받는다. 캐시는 {@link InstallationTokenCache}가 한다. */
	public InstallationToken createInstallationToken(long installationId) {
		TokenResponse body;
		try {
			body = this.rest.post()
				.uri("/app/installations/{installationId}/access_tokens", installationId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + this.jwt.create())
				.retrieve()
				.body(TokenResponse.class);
		}
		catch (RestClientException ex) {
			// 404(설치 없음)·속도 제한이 아닌 403(정지된 설치)은 다시 해도 같아서 GithubApiRejectedException이다 (S19)
			throw unavailable("설치 토큰 발급", installationId, ex);
		}
		if (body == null || body.token() == null || body.token().isBlank() || body.expiresAt() == null) {
			log.warn("GitHub 설치 토큰 응답에 값이 없어요: installation={}", installationId);
			throw new GithubApiUnavailableException();
		}
		try {
			return new InstallationToken(body.token(), Instant.parse(body.expiresAt()));
		}
		catch (DateTimeParseException ex) {
			log.warn("GitHub 설치 토큰의 만료 시각을 읽지 못했어요: installation={}", installationId);
			throw new GithubApiUnavailableException();
		}
	}

	/**
	 * 설치 토큰으로 설치 레포 목록의 한 페이지를 읽는다.
	 *
	 * @param page GitHub의 페이지 번호 (1부터)
	 * @param perPage 한 페이지 크기 (1~{@value #MAX_PER_PAGE})
	 */
	public RepositoryPage listRepositories(long installationId, String installationToken, int page, int perPage) {
		RepositoriesResponse body;
		try {
			body = this.rest.get()
				.uri(uri -> uri.path("/installation/repositories")
					.queryParam("per_page", perPage)
					.queryParam("page", page)
					.build())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
				.retrieve()
				.body(RepositoriesResponse.class);
		}
		catch (RestClientException ex) {
			throw unavailable("설치 레포 목록", installationId, ex);
		}
		if (body == null) {
			log.warn("GitHub 설치 레포 목록 응답이 비었어요: installation={}", installationId);
			throw new GithubApiUnavailableException();
		}
		if (body.totalCount() == null) {
			// GitHub 스키마에서 total_count는 필수다. 없으면 목록이 완전한지 알 수 없어서, 페이지 크기로 대신 채우지 않는다
			// (빠진 연결 끊기와 자동 연결이 이 값으로 판단한다, PR #14 2차 리뷰 반영).
			log.warn("GitHub 설치 레포 목록 응답에 total_count가 없어요: installation={}", installationId);
			throw new GithubApiUnavailableException();
		}
		List<InstalledRepository> repositories = body.repositories() == null ? List.of()
				: body.repositories()
					.stream()
					.filter(repo -> repo.id() != null && repo.fullName() != null && repo.defaultBranch() != null)
					.map(repo -> new InstalledRepository(repo.id(), repo.fullName(), repo.defaultBranch(),
							Boolean.TRUE.equals(repo.isPrivate())))
					.toList();
		return new RepositoryPage(body.totalCount(), repositories);
	}

	/**
	 * GitHub App 설치를 지운다 ({@code DELETE /app/installations/{installation_id}}, App JWT). 계정 삭제가 커밋된 뒤 부른다 (S15 만들 것 3,
	 * 5.16). GitHub 문서는 202(받아들임)와 404를 적는다. 2xx는 지운 것으로, 404는 이미 없는 것(사용자가 먼저 지움 등)이라 지운 것으로 본다.
	 *
	 * @return 지웠으면 {@link InstallationRemoval#DELETED}, 이미 없었으면 {@link InstallationRemoval#ALREADY_GONE}
	 * @throws GithubApiUnavailableException 그 밖의 응답이나 연결 실패
	 */
	public InstallationRemoval deleteInstallation(long installationId) {
		try {
			this.rest.delete()
				.uri("/app/installations/{installationId}", installationId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + this.jwt.create())
				.retrieve()
				.toBodilessEntity();
			return InstallationRemoval.DELETED;
		}
		catch (HttpClientErrorException.NotFound ex) {
			log.info("GitHub에 이미 없는 설치예요: installation={}", installationId);
			return InstallationRemoval.ALREADY_GONE;
		}
		catch (RestClientException ex) {
			throw unavailable("설치 삭제", installationId, ex);
		}
	}

	/**
	 * 앱 웹훅 전달 목록의 한 쪽을 읽는다 ({@code GET /app/hook/deliveries}, App JWT, S19 누락 복구). 한 쪽은 {@value #MAX_PER_PAGE}개다.
	 * GitHub 문서에 순서가 적혀 있지 않지만 문서의 예시 스크립트처럼 최신 전달부터 온다고 본다. 다음 쪽은 {@code Link} 헤더의 {@code cursor}로
	 * 읽는다.
	 *
	 * <p>필수 필드가 빠진 항목이 있으면 목록이 온전한지 알 수 없어 실패로 본다 (확인 지점을 넘기지 않게).
	 *
	 * @param cursor 앞 쪽이 알려 준 {@code cursor}. 첫 쪽이면 {@code null}
	 */
	public WebhookDeliveryPage listAppHookDeliveries(@Nullable String cursor) {
		ResponseEntity<DeliveryJson[]> response;
		try {
			response = this.rest.get()
				.uri(uri -> cursor == null
						? uri.path("/app/hook/deliveries").queryParam("per_page", MAX_PER_PAGE).build()
						: uri.path("/app/hook/deliveries")
							.queryParam("per_page", MAX_PER_PAGE)
							.queryParam("cursor", "{cursor}")
							.build(cursor))
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + this.jwt.create())
				.retrieve()
				.toEntity(DeliveryJson[].class);
		}
		catch (RestClientException ex) {
			throw unavailable("웹훅 전달 목록", NO_INSTALLATION, ex);
		}
		DeliveryJson[] body = response.getBody();
		if (body == null) {
			log.warn("GitHub 웹훅 전달 목록 응답이 비었어요");
			throw new GithubApiUnavailableException();
		}
		List<WebhookDelivery> deliveries = new ArrayList<>(body.length);
		for (DeliveryJson item : body) {
			deliveries.add(toDelivery(item));
		}
		return new WebhookDeliveryPage(deliveries, nextCursor(response.getHeaders().getFirst(HttpHeaders.LINK)));
	}

	/**
	 * 전달 하나를 다시 보내 달라고 한다 ({@code POST /app/hook/deliveries/{id}/attempts}, App JWT, S19). GitHub는 받아들이면 202다. 실제
	 * 전달은 GitHub가 따로 보낸다. 3일이 지난 전달은 재전송할 수 없다 [S35].
	 *
	 * @param deliveryId 전달 ID (숫자, GUID 아님)
	 * @throws GithubApiUnavailableException 거절(400·422 등)이나 장애
	 */
	public void redeliver(long deliveryId) {
		try {
			this.rest.post()
				.uri("/app/hook/deliveries/{deliveryId}/attempts", deliveryId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + this.jwt.create())
				.retrieve()
				.toBodilessEntity();
		}
		catch (RestClientException ex) {
			throw unavailable("웹훅 재전송 요청 delivery=" + deliveryId, NO_INSTALLATION, ex);
		}
	}

	/**
	 * 두 커밋 사이의 커밋 목록을 읽는다 ({@code GET /repos/{owner}/{repo}/compare/{base}...{head}}, 설치 토큰, S19 빈 커밋 목록 보완). 쪽을
	 * 나누지 않아 {@value #COMPARE_MAX_COMMITS}개까지다. 커밋별 파일 목록은 문서상 보장되지 않아 {@link #getCommitFiles}로 따로 읽는다.
	 *
	 * @param fullName {@code owner/name}
	 * @throws GithubApiRejectedException 레포·커밋이 없거나(404) 비교할 수 없음(422)
	 */
	public ComparedCommits compare(long installationId, String installationToken, String fullName, String base,
			String head) {
		String[] ownerAndName = splitFullName(fullName);
		CompareJson body;
		try {
			body = get(apiUri("/repos/{owner}/{repo}/compare/{basehead}", ownerAndName[0], ownerAndName[1],
					base + "..." + head), installationToken, CompareJson.class)
				.body();
		}
		catch (RestClientException ex) {
			throw unavailable("커밋 비교", installationId, ex);
		}
		if (body == null || body.totalCommits() == null || body.commits() == null) {
			log.warn("GitHub 커밋 비교 응답에 값이 없어요: installation={}", installationId);
			throw new GithubApiUnavailableException();
		}
		List<ComparedCommits.Commit> commits = new ArrayList<>(body.commits().size());
		for (CompareCommitJson commit : body.commits()) {
			if (commit == null || commit.sha() == null || commit.sha().isBlank()) {
				log.warn("GitHub 커밋 비교 응답의 커밋에 sha가 없어요: installation={}", installationId);
				throw new GithubApiUnavailableException();
			}
			String message = commit.commit() == null || commit.commit().message() == null ? ""
					: commit.commit().message();
			commits.add(new ComparedCommits.Commit(commit.sha(), message));
		}
		return new ComparedCommits(body.totalCommits(), commits);
	}

	/**
	 * 커밋 하나가 바꾼 파일을 읽는다 ({@code GET /repos/{owner}/{repo}/commits/{ref}}, 설치 토큰, S19). 파일이 300개를 넘으면 GitHub가
	 * 나머지를 {@code Link} 헤더의 다음 쪽으로 주니 끝까지 따라 읽는다. GitHub는 {@value #COMMIT_MAX_FILES}개까지만 주므로, 그만큼 받으면 더
	 * 읽지 않는다. 그때는 잘렸을 수 있으니 부르는 쪽이 개수를 보고 알린다 (S19 리뷰 반영).
	 *
	 * @param fullName {@code owner/name}
	 * @throws GithubApiRejectedException 레포·커밋이 없음(404) 등
	 * @see <a href="https://docs.github.com/en/rest/commits/commits#get-a-commit">GitHub 문서 (Get a commit)</a>
	 */
	public List<CommitFile> getCommitFiles(long installationId, String installationToken, String fullName, String sha) {
		String[] ownerAndName = splitFullName(fullName);
		@Nullable URI next = apiUri("/repos/{owner}/{repo}/commits/{ref}", ownerAndName[0], ownerAndName[1], sha);
		List<CommitFile> files = new ArrayList<>();
		for (int page = 1; next != null && files.size() < COMMIT_MAX_FILES; page++) {
			if (page > COMMIT_MAX_PAGES) {
				log.warn("GitHub 커밋 조회의 파일 목록이 {}쪽을 넘어요: installation={}", COMMIT_MAX_PAGES, installationId);
				throw new GithubApiUnavailableException();
			}
			Fetched<CommitJson> fetched;
			try {
				fetched = get(next, installationToken, CommitJson.class);
			}
			catch (RestClientException ex) {
				throw unavailable("커밋 조회", installationId, ex);
			}
			CommitJson body = fetched.body();
			if (body == null) {
				log.warn("GitHub 커밋 조회 응답이 비었어요: installation={}", installationId);
				throw new GithubApiUnavailableException();
			}
			if (body.files() != null) {
				for (CommitFileJson file : body.files()) {
					if (file == null || file.filename() == null || file.filename().isEmpty() || file.status() == null) {
						log.warn("GitHub 커밋 조회 응답의 파일에 값이 없어요: installation={}", installationId);
						throw new GithubApiUnavailableException();
					}
					files.add(new CommitFile(file.filename(), file.status(), file.previousFilename()));
				}
			}
			next = nextLink(fetched.headers().getFirst(HttpHeaders.LINK));
		}
		return files;
	}

	/** 설치 삭제의 결과. */
	public enum InstallationRemoval {

		/** 이번에 지웠다 (2xx, 문서상 202). */
		DELETED,

		/** GitHub에 이미 없었다 (404). */
		ALREADY_GONE

	}

	private static GithubApiUnavailableException unavailable(String operation, long installationId,
			RestClientException ex) {
		// 예외 메시지에는 응답 본문이 들어 있을 수 있어 로그에 싣지 않는다. 상태 코드나 예외 종류만 남긴다.
		if (ex instanceof RestClientResponseException response) {
			int status = response.getStatusCode().value();
			log.warn("GitHub API 호출이 실패했어요: {}, installation={}, status={}", operation, installationId, status);
			return isPermanent(response) ? new GithubApiRejectedException(status) : new GithubApiUnavailableException();
		}
		log.warn("GitHub API에 닿지 못했어요: {}, installation={}, error={}", operation, installationId,
				Objects.requireNonNullElse(ex.getCause(), ex).getClass().getName());
		return new GithubApiUnavailableException();
	}

	/** API 주소 아래 경로를 만든다. 경로 변수는 인코딩한다. */
	private URI apiUri(String pathTemplate, Object... variables) {
		return UriComponentsBuilder.fromUri(this.baseUrl).path(pathTemplate).encode().buildAndExpand(variables).toUri();
	}

	/**
	 * 설치 토큰으로 GET 한다. 3xx면 {@code location}을 따라가고({@value #MAX_REDIRECTS}번까지), 4xx·5xx는 {@code retrieve()}처럼
	 * {@link RestClientResponseException}으로 던진다.
	 *
	 * @throws RestClientException 실패 응답이나 연결 실패
	 * @throws GithubApiUnavailableException 옮겨 갈 주소가 없거나 읽을 수 없거나 API 주소 밖이거나 너무 여러 번 옮겨 감
	 */
	private <T> Fetched<T> get(URI uri, String installationToken, Class<T> type) {
		URI current = sameOrigin(uri);
		for (int redirects = 0;; redirects++) {
			Fetched<T> fetched = this.rest.get()
				.uri(current)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
				.exchange((request, response) -> {
					HttpStatusCode status = response.getStatusCode();
					if (status.is3xxRedirection()) {
						return new Fetched<T>(status.value(), null, response.getHeaders());
					}
					if (status.isError()) {
						ERROR_HANDLER.handleError(request.getURI(), request.getMethod(), response);
					}
					return new Fetched<>(status.value(), response.bodyTo(type), response.getHeaders());
				});
			if (!HttpStatusCode.valueOf(fetched.status()).is3xxRedirection()) {
				return fetched;
			}
			URI location = location(fetched);
			if (location == null || redirects >= MAX_REDIRECTS) {
				log.warn("GitHub API가 옮겨 갈 주소를 주지 않았거나 너무 여러 번 옮겨 가요: status={}, redirects={}", fetched.status(),
						redirects);
				throw new GithubApiUnavailableException();
			}
			current = sameOrigin(current.resolve(location));
		}
	}

	/**
	 * 3xx의 {@code location}. 주소로 읽을 수 없으면 다음 쪽 링크({@link #nextLink})처럼 일시 장애로 본다. 값에 레포 경로가 들어 있을 수 있어
	 * 로그에 남기지 않는다 (S19 리뷰 반영).
	 */
	private static @Nullable URI location(Fetched<?> fetched) {
		try {
			return fetched.headers().getLocation();
		}
		catch (IllegalArgumentException ex) {
			log.warn("GitHub API가 준 옮겨 갈 주소를 읽지 못했어요: status={}", fetched.status());
			throw new GithubApiUnavailableException();
		}
	}

	/** {@code Link} 헤더의 다음 쪽 주소. 다음 쪽이 없으면 {@code null}. */
	private @Nullable URI nextLink(@Nullable String linkHeader) {
		if (linkHeader == null) {
			return null;
		}
		Matcher matcher = NEXT_LINK.matcher(linkHeader);
		if (!matcher.find()) {
			return null;
		}
		try {
			return sameOrigin(this.baseUrl.resolve(matcher.group(1)));
		}
		catch (IllegalArgumentException ex) {
			log.warn("GitHub API의 다음 쪽 주소를 읽지 못했어요");
			throw new GithubApiUnavailableException();
		}
	}

	/** API 주소와 출처(scheme·host·port)가 같은 주소만 따라간다 (설치 토큰이 다른 곳으로 가지 않게). */
	private URI sameOrigin(URI uri) {
		if (!sameOrigin(this.baseUrl, uri)) {
			log.warn("GitHub API가 API 주소 밖으로 보내려 해서 따라가지 않아요: host={}", uri.getHost());
			throw new GithubApiUnavailableException();
		}
		return uri;
	}

	static boolean sameOrigin(URI base, URI uri) {
		return uri.getScheme() != null && uri.getScheme().equalsIgnoreCase(base.getScheme()) && uri.getHost() != null
				&& uri.getHost().equalsIgnoreCase(base.getHost()) && port(uri) == port(base);
	}

	private static int port(URI uri) {
		if (uri.getPort() != -1) {
			return uri.getPort();
		}
		return "http".equalsIgnoreCase(uri.getScheme()) ? 80 : 443;
	}

	/** 응답 하나 (3xx면 본문 없음). */
	private record Fetched<T>(int status, @Nullable T body, HttpHeaders headers) {
	}

	/**
	 * 다시 해도 같은 답일 거절인지 (S19). 404·410(없음), 422(처리할 수 없음), 속도 제한이 아닌 403(권한 없음·정지된 설치)이다. 속도 제한 403은
	 * GitHub 문서대로 {@code retry-after}가 있거나 {@code x-ratelimit-remaining}이 0이다. secondary rate limit은 둘 다 없을 수 있고 오류
	 * 메시지로 알리므로("an error message that indicates that you exceeded a secondary rate limit") 본문에 {@code rate limit}이 있어도
	 * 속도 제한으로 본다 (S19 리뷰 반영). 본문은 이 판단에만 쓰고 남기지 않는다. 401(JWT·토큰 문제), 429, 5xx는 일시 장애로 본다.
	 *
	 * @see <a href="https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api">GitHub 문서 (속도 제한)</a>
	 */
	static boolean isPermanent(RestClientResponseException response) {
		int status = response.getStatusCode().value();
		if (status == 404 || status == 410 || status == 422) {
			return true;
		}
		if (status != 403) {
			return false;
		}
		HttpHeaders headers = response.getResponseHeaders();
		if (headers != null && (headers.getFirst(HttpHeaders.RETRY_AFTER) != null
				|| "0".equals(headers.getFirst("x-ratelimit-remaining")))) {
			return false;
		}
		return !response.getResponseBodyAsString(StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains("rate limit");
	}

	/** {@code Link} 헤더에서 다음 쪽의 {@code cursor}를 꺼낸다. 다음 쪽이 없으면 {@code null}. */
	static @Nullable String nextCursor(@Nullable String linkHeader) {
		if (linkHeader == null) {
			return null;
		}
		Matcher matcher = NEXT_LINK.matcher(linkHeader);
		if (!matcher.find()) {
			return null;
		}
		String cursor = UriComponentsBuilder.fromUriString(matcher.group(1)).build().getQueryParams().getFirst("cursor");
		if (cursor == null || cursor.isEmpty()) {
			log.warn("GitHub 웹훅 전달 목록의 다음 쪽 주소에 cursor가 없어요");
			throw new GithubApiUnavailableException();
		}
		return UriUtils.decode(cursor, StandardCharsets.UTF_8);
	}

	private static WebhookDelivery toDelivery(DeliveryJson item) {
		if (item == null || item.id() == null || item.guid() == null || item.guid().isEmpty()
				|| item.deliveredAt() == null || item.status() == null || item.event() == null) {
			log.warn("GitHub 웹훅 전달 목록의 항목에 필수 값이 없어요");
			throw new GithubApiUnavailableException();
		}
		Instant deliveredAt;
		try {
			deliveredAt = OffsetDateTime.parse(item.deliveredAt()).toInstant();
		}
		catch (DateTimeParseException ex) {
			log.warn("GitHub 웹훅 전달 목록의 전달 시각을 읽지 못했어요: delivery={}", item.id());
			throw new GithubApiUnavailableException();
		}
		return new WebhookDelivery(item.id(), item.guid(), deliveredAt, Boolean.TRUE.equals(item.redelivery()),
				item.status(), item.statusCode() == null ? 0 : item.statusCode(), item.event());
	}

	private static String[] splitFullName(String fullName) {
		String[] ownerAndName = fullName.split("/", 2);
		if (ownerAndName.length != 2 || ownerAndName[0].isEmpty() || ownerAndName[1].isEmpty()) {
			throw new IllegalArgumentException("레포 이름은 owner/name 모양이어야 해요");
		}
		return ownerAndName;
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record TokenResponse(@Nullable String token, @JsonProperty("expires_at") @Nullable String expiresAt) {

		@Override
		public String toString() {
			return "TokenResponse[token=***, expiresAt=" + this.expiresAt + "]";
		}

	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record RepositoriesResponse(@JsonProperty("total_count") @Nullable Integer totalCount,
			@Nullable List<RepositoryJson> repositories) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record RepositoryJson(@Nullable Long id, @JsonProperty("full_name") @Nullable String fullName,
			@JsonProperty("default_branch") @Nullable String defaultBranch,
			@JsonProperty("private") @Nullable Boolean isPrivate) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record DeliveryJson(@Nullable Long id, @Nullable String guid, @JsonProperty("delivered_at") @Nullable String deliveredAt,
			@Nullable Boolean redelivery, @Nullable String status, @JsonProperty("status_code") @Nullable Integer statusCode,
			@Nullable String event) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record CompareJson(@JsonProperty("total_commits") @Nullable Integer totalCommits,
			@Nullable List<CompareCommitJson> commits) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record CompareCommitJson(@Nullable String sha, @Nullable CommitDetailJson commit) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record CommitDetailJson(@Nullable String message) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record CommitJson(@Nullable List<CommitFileJson> files) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record CommitFileJson(@Nullable String filename, @Nullable String status,
			@JsonProperty("previous_filename") @Nullable String previousFilename) {
	}

}
