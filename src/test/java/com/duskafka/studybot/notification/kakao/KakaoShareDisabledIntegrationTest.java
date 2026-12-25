package com.duskafka.studybot.notification.kakao;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S29 수용 기준: 카카오 앱의 대표 어드민 키를 설정하지 않은 서버 (만들 것 4, 사람이 정함 2026-12-23 "두되 없으면 기능만 꺼짐"). 앱은 뜨고 카카오톡 공유
 * 결과만 받지 않는다. 환경 변수가 없으면 설정은 빈 글자다 (main application.yaml).
 */
@IntegrationTest
@TestPropertySource(properties = "studybot.kakao.primary-admin-key=")
class KakaoShareDisabledIntegrationTest {

	private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private long owner;

	private long studyId;

	@BeforeEach
	void setUp() {
		StudyDayRows rows = new StudyDayRows(jdbc);
		owner = rows.newUser("s29-disabled-owner");
		studyId = rows.standardStudy(rows.newUser("s29-disabled-member")).studyId();
		rows.joinAsOwner(studyId, owner, NOV_1);
		clock.setInstant(seoul(DAY, 21, 0));
	}

	@ParameterizedTest
	@ValueSource(strings = { "KakaoAK ", "KakaoAK null", "KakaoAK test-kakao-primary-admin-key" })
	@DisplayName("S29: 키가 없는 서버는 무엇을 보내도 웹훅에 404로 답하고 수신함에 남기지 않는다")
	void webhookIsNotFound(String authorization) {
		MvcTestResult result = mvc.post()
			.uri("/webhooks/kakao-share")
			.contentType(MediaType.APPLICATION_JSON)
			.header(HttpHeaders.AUTHORIZATION, authorization)
			.header("X-Kakao-Resource-ID", "s29-disabled")
			.content("{\"CHAT_TYPE\":\"MultiChat\"}")
			.exchange();

		assertThat(result).hasStatus(404);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(jdbc.sql("select count(*) from studybot.webhook_inbox where delivery_id = 's29-disabled'")
			.query(Long.class)
			.single()).isZero();
	}

	@Test
	@DisplayName("S29: 키가 없는 서버는 방장의 공유 카드에도 토큰을 넣지 않는다")
	void ownersCardHasNoToken() {
		JsonNode card = TestApi.json(new TestApi(mvc, jdbc).getWithParams(owner,
				"/api/studies/" + studyId + "/share-card", "type", "today"));

		assertThat(card.path("type").asString()).isEqualTo("today");
		assertThat(card.path("kakaoCallbackToken").isNull()).isTrue();
	}

	@Test
	@DisplayName("S29: 키를 빼기 전에 받아 둔 공유 결과는 키가 없는 서버에서도 마저 처리한다 (DEAD로 쌓이지 않음)")
	void rowsReceivedBeforeTheKeyWasRemovedAreProcessed(@Autowired InboxIntake inbox,
			@Autowired InboxProcessor processor) {
		inbox.receive(WebhookSource.KAKAO, "s29-disabled-leftover", "kakao-share",
				"{\"studyId\":%d,\"studyDay\":\"2026-11-20\"}".formatted(studyId));
		long inboxId = jdbc.sql("select id from studybot.webhook_inbox where delivery_id = 's29-disabled-leftover'")
			.query(Long.class)
			.single();

		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);
	}

}
