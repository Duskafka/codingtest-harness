package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 그날의 수동 인증 (R7, S22). {@code GET /api/studies/{id}/days/{date}/self-reports}. 그날 상세의 최근 풀이는 50개까지라 풀이가 많은
 * 날에는 수동 인증이 빠질 수 있다. 다른 멤버가 3일까지 모든 수동 인증에 반대할 수 있도록 따로 모두 준다 (사람이 정함 2026-12-22 S22 세션 "S23
 * 전에 작은 PR").
 */
class DaySelfReportsIntegrationTest extends AppealTestSupport {

	private static final String PATH = "/api/studies/{id}/days/{date}/self-reports";

	private MvcTestResult selfReports(long userId, long studyId) {
		return api.get(userId, PATH, studyId, DAY);
	}

	private static List<Long> ids(JsonNode page) {
		return page.get("content").valueStream().map(row -> row.get("selfReport").get("id").asLong()).toList();
	}

	@Test
	@DisplayName("R7: 그날 풀이가 50개를 넘어 최근 풀이에서 빠진 수동 인증도 모두 나오고, 그 ID로 반대할 수 있다. 메모는 없다")
	void reportsPushedOutOfRecentSolvesCanStillBeObjectedTo() {
		LedgerStudy study = study("s22-all", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		for (int i = 0; i < 50; i++) {
			push(study.memberId(), Integer.toString(2000 + i), seoul(DAY, 11, 0).plusSeconds(i));
		}
		JsonNode recent = ok(api.get(study.ownerId(), "/api/studies/{id}/days/{date}", study.studyId(), DAY))
			.get("recentSolves");
		assertThat(recent.size()).isEqualTo(50);
		assertThat(recent.valueStream().filter(row -> !row.get("selfReport").isNull())).as("최근 풀이의 수동 인증").isEmpty();

		JsonNode page = ok(selfReports(study.ownerId(), study.studyId()));

		assertThat(ids(page)).containsExactly(reportId);
		JsonNode row = page.get("content").get(0);
		assertThat(row.get("userId").asLong()).isEqualTo(study.memberId());
		assertThat(row.get("login").asString()).startsWith("s22-all-member");
		assertThat(row.get("platform").asString()).isEqualTo("BOJ");
		assertThat(row.get("problemNo").asString()).isEqualTo("1000");
		assertThat(row.get("source").asString()).isEqualTo("SELF_REPORT");
		assertThat(row.get("receivedAt").asString()).isEqualTo(seoul(DAY, 10, 0).toString());
		assertThat(row.get("selfReport").get("evidenceUrl").asString()).isEqualTo("https://example.com/proof/1000");
		assertThat(page.toString()).doesNotContain("메모 1000");
		judge(study);
		filedId(object(study.ownerId(), study.studyId(), reportId));
	}

	@Test
	@DisplayName("R7: 지금 센 수동 인증만 나온다. 철회했거나 반대가 인정된 것, GitHub 풀이, 다른 날과 다른 스터디의 수동 인증은 없다")
	void onlyCountedReportsOfTheDay() {
		LedgerStudy study = study("s22-only", "FINE");
		LedgerStudy other = study("s22-only-other", "FINE");
		long counted = selfReport(study.studyId(), study.memberId(), "1000");
		long withdrawn = selfReport(study.studyId(), study.memberId(), "1001");
		long rejected = selfReport(study.studyId(), study.memberId(), "1002");
		selfReport(other.studyId(), other.memberId(), "1003");
		push(study.memberId(), "2000", seoul(DAY, 11, 0));
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{rid}", study.studyId(), withdrawn))
			.hasStatus(HttpStatus.NO_CONTENT);
		long appealId = filedId(object(study.ownerId(), study.studyId(), rejected));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(ids(ok(selfReports(study.ownerId(), study.studyId())))).containsExactly(counted);

		clock.setInstant(seoul(DAY.plusDays(1), 10, 0));
		assertThat(ids(ok(api.get(study.ownerId(), PATH, study.studyId(), DAY.plusDays(1))))).isEmpty();
	}

	@Test
	@DisplayName("S22: 그날의 수동 인증은 늦게 낸 것부터 페이지로 나눈다. 크기는 50까지다")
	void newestFirstAndPaged() {
		LedgerStudy study = study("s22-day-page", "FINE");
		long first = selfReport(study.studyId(), study.memberId(), "1000");
		long second = selfReport(study.studyId(), study.ownerId(), "1000");
		clock.setInstant(seoul(DAY, 12, 0));
		long third = selfReport(study.studyId(), study.memberId(), "1001");

		JsonNode all = ok(selfReports(study.memberId(), study.studyId()));
		assertThat(ids(all)).as("같은 시각에 낸 것은 나중 것부터").containsExactly(third, second, first);
		assertThat(all.get("page").get("size").asInt()).isEqualTo(20);

		String path = "/api/studies/" + study.studyId() + "/days/" + DAY + "/self-reports";
		JsonNode last = ok(api.getWithParams(study.memberId(), path, "page", "1", "size", "2"));
		assertThat(ids(last)).containsExactly(first);
		assertThat(last.get("page").get("totalElements").asLong()).isEqualTo(3);
		assertThat(last.get("page").get("totalPages").asInt()).isEqualTo(2);
		assertThat(api.getWithParams(study.memberId(), path, "size", "51")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(study.memberId(), path, "page", "-1")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("T19: 다른 스터디의 멤버와 탈퇴한 멤버에게 그날의 수동 인증은 404고, 로그인하지 않으면 401이다")
	void t19OnlyMembersSeeTheReports() {
		LedgerStudy study = study("s22-day-t19", "FINE");
		LedgerStudy other = study("s22-day-t19-other", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long left = rows.newUser("s22-day-t19-left");
		rows.leave(rows.join(study.studyId(), left, DAY), seoul(DAY, 9, 0));

		assertThat(ids(ok(selfReports(study.ownerId(), study.studyId())))).containsExactly(reportId);
		assertThat(selfReports(other.memberId(), study.studyId())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(selfReports(left, study.studyId())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.get().uri(PATH, study.studyId(), DAY)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@DisplayName("S22: 볼 수 있는 날은 그날 상세와 같다. 아직 오지 않은 날, 스터디가 생기기 전 날, 틀린 날짜는 400이다")
	void sameDaysAsTheDayDetail() {
		LedgerStudy study = study("s22-day-range", "FINE");

		for (String date : List.of(DAY.plusDays(1).toString(), "2020-01-01", "2026-13-01")) {
			MvcTestResult result = api.get(study.memberId(), PATH, study.studyId(), date);
			assertThat(result).as(date).hasStatus(HttpStatus.BAD_REQUEST);
			assertThat(TestApi.json(result).get("status").asInt()).isEqualTo(400);
		}
	}

}
