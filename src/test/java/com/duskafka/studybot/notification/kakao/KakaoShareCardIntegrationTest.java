package com.duskafka.studybot.notification.kakao;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S29: 공유 카드의 {@code kakaoCallbackToken} (만들 것 2, 결정 제안서 022 '토큰', T19). 카카오톡 공유 결과를 어느 스터디의 어느 날로 셀지는 이
 * 토큰으로만 정해지니, 방장에게만 준다. 주간 카드에 없는 것은 WeeklySettlementNotificationIntegrationTest가 본다.
 */
@IntegrationTest
class KakaoShareCardIntegrationTest {

	private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private KakaoShareTokens tokens;

	private TestApi api;

	private long owner;

	private long member;

	private long studyId;

	@BeforeEach
	void setUp() {
		StudyDayRows rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		owner = rows.newUser("s29-card-owner");
		member = rows.newUser("s29-card-member");
		studyId = rows.standardStudy(member).studyId();
		rows.joinAsOwner(studyId, owner, NOV_1);
		clock.setInstant(seoul(DAY, 21, 0));
	}

	@Test
	@DisplayName("S29: 방장의 오늘 카드에는 그 스터디와 카드가 보여 주는 날의 토큰이 있다")
	void ownersTodayCardCarriesAToken() {
		JsonNode card = TestApi.json(todayCard(owner));

		assertThat(card.path("studyDay").asString()).isEqualTo("2026-11-20");
		assertThat(tokens.verify(card.path("kakaoCallbackToken").asString(""))).contains(new SharedDay(studyId, DAY));
	}

	@Test
	@DisplayName("T19: 방장이 아닌 멤버의 카드에는 토큰이 없다 (null)")
	void t19OtherMembersGetNoToken() {
		JsonNode card = TestApi.json(todayCard(member));

		assertThat(card.has("kakaoCallbackToken")).isTrue();
		assertThat(card.path("kakaoCallbackToken").isNull()).isTrue();
	}

	private MvcTestResult todayCard(long userId) {
		return api.getWithParams(userId, "/api/studies/" + studyId + "/share-card", "type", "today");
	}

}
