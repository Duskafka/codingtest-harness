package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * springdoc-openapi로 API 명세를 생성한다 (S01 만들 것 6번, api.md 4.4).
 * 명세 엔드포인트는 기본으로 꺼 두고, {@code springdoc.api-docs.enabled=true}로 켠다 (알려진 충돌 8번, PR 판단 기록).
 */
class OpenApiIntegrationTest {

	/**
	 * 프론트의 API 클라이언트 타입을 만드는 원본 명세 (S16 만들 것 1, frontend.md 7장). 레포 루트 기준 경로다. Gradle 테스트는 프로젝트
	 * 디렉터리에서 돈다.
	 */
	static final Path SNAPSHOT = Path.of("frontend", "openapi.json");

	/** 참이면 명세 파일을 지금 명세로 다시 쓴다. build.gradle이 {@code -PupdateOpenApi=true}를 이 시스템 속성으로 넘긴다. */
	static final String UPDATE_PROPERTY = "studybot.openapi.update";

	/** 명세가 다를 때 실패 메시지에 보여 줄 다른 곳의 최대 수. */
	static final int MAX_DIFFERENCES = 20;

	static final String UPDATE_COMMAND = "./gradlew test --tests 'com.duskafka.studybot.OpenApiIntegrationTest' -PupdateOpenApi=true";

	@Nested
	@IntegrationTest
	// 키 순서를 고정해 명세 파일이 실행마다 같은 모양이 되게 한다 (S16).
	@TestPropertySource(properties = { "springdoc.api-docs.enabled=true", "springdoc.writer-with-order-by-keys=true" })
	class WhenEnabled {

		private static final JsonMapper JSON = JsonMapper.builder()
			.enable(SerializationFeature.INDENT_OUTPUT)
			.build();

		@Autowired
		private MockMvcTester mvc;

		@Test
		@DisplayName("S01: 명세를 켜면 /v3/api-docs가 OpenAPI 3 명세(JSON)를 준다")
		void generatesOpenApiDocument() {
			MvcTestResult result = mvc.get().uri("/v3/api-docs").exchange();

			assertThat(result).hasStatus(HttpStatus.OK).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
			assertThat(result).bodyJson().extractingPath("$.openapi").asString().startsWith("3.");
			assertThat(result).bodyJson().extractingPath("$.info").isNotNull();
		}

		@Test
		@DisplayName("S01: 테스트 전용 엔드포인트는 다른 테스트의 컨텍스트와 명세에 섞이지 않는다")
		void testOnlyEndpointsAreNotScanned() {
			MvcTestResult result = mvc.get().uri("/v3/api-docs").exchange();

			assertThat(result).bodyText().doesNotContain("/test/errors");
		}

		/**
		 * 테스트 지원 클래스가 {@code @Import}로만 쓰는 엔드포인트(S04 {@code LoginTestSupport})가 컴포넌트 스캔으로 다른 컨텍스트와 명세에
		 * 섞이지 않는다 (S16). 섞이면 커밋된 명세(frontend/openapi.json)와 프론트 타입에 운영 앱에 없는 경로가 생긴다.
		 */
		@Test
		@DisplayName("S16: 테스트 지원 클래스의 엔드포인트(/api/test/csrf, /webhooks/test)는 명세에 없다")
		void testSupportEndpointsAreNotDocumented() {
			JsonNode paths = apiDocs().path("paths");

			assertThat(paths.has("/api/test/csrf")).isFalse();
			assertThat(paths.has("/webhooks/test")).isFalse();
		}

		/**
		 * 명세의 null 표시 (S16). 프론트 타입이 응답 필드를 모두 선택 항목으로 보지 않게, record의 구성 요소 중 jspecify {@code @Nullable}이
		 * 없는 것은 required로, {@code @Nullable}만 있는 것은 null을 허용하는 선택 항목으로 적는다. 요청 record의 {@code @Nullable @NotNull}은
		 * 빠지면 400이니 required이고 null을 허용하지 않는다.
		 */
		@Test
		@DisplayName("S16: 명세에서 record의 @Nullable이 아닌 구성 요소는 required, @Nullable만 붙은 것은 null을 허용한다")
		void recordNullabilityIsDocumented() {
			JsonNode schemas = apiDocs().path("components").path("schemas");

			JsonNode me = schemas.path("MeResponse");
			assertThat(texts(me.path("required"))).contains("id", "githubLogin").doesNotContain("avatarUrl");
			assertThat(texts(me.path("properties").path("avatarUrl").path("type"))).containsExactlyInAnyOrder("string", "null");
			assertThat(texts(me.path("properties").path("githubLogin").path("type"))).containsExactly("string");

			JsonNode member = schemas.path("MemberResponse");
			assertThat(texts(member.path("properties").path("result").path("type"))).contains("null");
			JsonNode resultEnum = member.path("properties").path("result").path("enum");
			assertThat(texts(resultEnum)).contains("SUCCESS");
			// 문자열 "null"이 아니라 JSON null이어야 한다
			assertThat(resultEnum.valueStream().anyMatch(JsonNode::isNull)).isTrue();

			JsonNode repositories = schemas.path("RepositoriesResponse");
			assertThat(texts(repositories.path("required"))).contains("repositories").doesNotContain("installation");
			assertThat(repositories.path("properties").path("installation").path("anyOf").toString())
				.contains("#/components/schemas/InstallationResponse")
				.contains("\"null\"");

			JsonNode updateRules = schemas.path("UpdateRulesRequest");
			assertThat(texts(updateRules.path("required"))).contains("basedOnRuleId", "dailyGoal");
			assertThat(texts(updateRules.path("properties").path("basedOnRuleId").path("type"))).doesNotContain("null");

			JsonNode selfReport = schemas.path("SelfReportRequest");
			assertThat(texts(selfReport.path("required"))).doesNotContain("evidenceUrl", "memo");
			assertThat(texts(selfReport.path("properties").path("evidenceUrl").path("type"))).contains("null");

			// @JsonProperty로 이름을 바꾼 구성 요소는 바꾼 이름으로 required다
			assertThat(texts(schemas.path("RepositoryResponse").path("required"))).contains("private").doesNotContain("isPrivate");
		}

		private JsonNode apiDocs() {
			MvcTestResult result = mvc.get().uri("/v3/api-docs").exchange();
			assertThat(result).hasStatus(HttpStatus.OK);
			return JSON.readTree(result.getResponse().getContentAsByteArray());
		}

		/** 문자열 하나나 배열을 문자열 목록으로 ({@code type}은 하나면 문자열, 여럿이면 배열이다). JSON null은 "null"이다. */
		private static List<String> texts(JsonNode node) {
			if (node.isArray()) {
				List<String> values = new ArrayList<>();
				node.forEach(item -> values.add(item.isNull() ? "null" : item.asString()));
				return values;
			}
			return node.isMissingNode() ? List.of() : List.of(node.asString());
		}

		/**
		 * 커밋된 {@code frontend/openapi.json}이 지금 명세와 같은지 본다 (S16, 사람이 정함 2026-11-30 "백엔드 테스트가 비교"). 프론트는 이
		 * 파일로 API 타입을 만들므로 백엔드 API를 바꾼 PR은 이 파일도 같이 갱신해야 한다. 요청 주소에 따라 달라지는 {@code servers}는 뺀다.
		 */
		@Test
		@DisplayName("S16: 커밋된 frontend/openapi.json이 지금 명세와 같다 (프론트 API 타입의 원본)")
		void committedSnapshotMatchesCurrentDocument() throws IOException {
			ObjectNode current = (ObjectNode) apiDocs();
			current.remove("servers");

			if (Boolean.getBoolean(UPDATE_PROPERTY)) {
				Files.writeString(SNAPSHOT, JSON.writeValueAsString(current) + "\n", StandardCharsets.UTF_8);
				return;
			}

			assertThat(SNAPSHOT).as("명세 파일이 없어요. 만들려면: %s", UPDATE_COMMAND).exists();
			JsonNode committed = JSON.readTree(Files.readString(SNAPSHOT, StandardCharsets.UTF_8));
			List<String> differences = new ArrayList<>();
			diff("", committed, current, differences);
			assertThat(differences)
				.as("frontend/openapi.json이 지금 API와 달라요(다른 곳, 앞의 %d개). API를 바꿨다면 갱신하세요: %s", MAX_DIFFERENCES,
						UPDATE_COMMAND)
				.isEmpty();
		}

		/** 두 JSON에서 다른 곳의 JSON Pointer를 모은다. 메시지가 명세 전체를 찍지 않게 앞의 몇 개만. */
		private static void diff(String pointer, JsonNode expected, JsonNode actual, List<String> differences) {
			if (differences.size() >= MAX_DIFFERENCES) {
				return;
			}
			if (expected.isObject() && actual.isObject()) {
				Set<String> names = new TreeSet<>(expected.propertyNames());
				names.addAll(actual.propertyNames());
				for (String name : names) {
					String child = pointer + "/" + name.replace("~", "~0").replace("/", "~1");
					if (!expected.has(name) || !actual.has(name)) {
						differences.add(child + (expected.has(name) ? " (지금 명세에 없음)" : " (파일에 없음)"));
					}
					else {
						diff(child, expected.get(name), actual.get(name), differences);
					}
				}
			}
			else if (!expected.equals(actual)) {
				differences.add(pointer + ": 파일 " + abbreviate(expected) + " / 지금 " + abbreviate(actual));
			}
		}

		private static String abbreviate(JsonNode node) {
			String text = node.toString();
			return text.length() <= 120 ? text : text.substring(0, 120) + "…";
		}

	}

	@Nested
	@IntegrationTest
	class ByDefault {

		@Autowired
		private MockMvcTester mvc;

		@Test
		@DisplayName("S01: 기본 설정에서는 명세 엔드포인트가 꺼져 있다 (404)")
		void apiDocsAreDisabled() {
			assertThat(mvc.get().uri("/v3/api-docs")).hasStatus(HttpStatus.NOT_FOUND);
		}

	}

}
