package com.duskafka.studybot.notification.webpush;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.notification.persistence.NotificationQueue.ClaimedNotification;
import java.time.Instant;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 웹 푸시 Topic: 같은 값이면 아직 전달되지 않은 옛 메시지를 새것이 덮는다 (RFC 8030 5.4). */
class WebPushTopicTest {

	private static final Instant NOW = Instant.parse("2026-12-11T00:00:00Z");

	@Test
	@DisplayName("S22: 같은 스터디의 이의 알림은 Topic이 서로 달라 새 이의가 옛 이의의 알림을 덮지 않는다")
	void appealsDoNotReplaceEachOther() {
		String first = WebPushSender.topicOf(notification(101, "APPEAL"));
		String second = WebPushSender.topicOf(notification(102, "APPEAL"));

		assertThat(first).isNotEqualTo(second).matches("[A-Za-z0-9_-]{1,32}");
		assertThat(WebPushSender.topicOf(notification(Long.MAX_VALUE, "APPEAL"))).matches("[A-Za-z0-9_-]{1,32}");
		assertThat(WebPushSender.topicOf(notification(101, "RULE_CHANGED"))).as("규칙 알림은 새것이 덮는다")
			.isEqualTo(WebPushSender.topicOf(notification(102, "RULE_CHANGED")));
	}

	@Test
	@DisplayName("S27: 이어가기 질문과 기수 요약은 Topic이 달라 서로 덮지 않고, 기수가 다르면 같은 종류끼리도 덮지 않는다")
	void seasonNotificationsDoNotReplaceEachOther() {
		LocalDate firstSeasonEnd = LocalDate.of(2026, 11, 28);
		LocalDate secondSeasonEnd = LocalDate.of(2026, 12, 26);

		assertThat(Stream
			.of(notification(1, "SEASON_CONTINUE", firstSeasonEnd), notification(2, "SEASON_CONTINUE", secondSeasonEnd),
					notification(3, "SEASON_SUMMARY", firstSeasonEnd), notification(4, "SEASON_SUMMARY", secondSeasonEnd))
			.map(WebPushSender::topicOf)).doesNotHaveDuplicates()
			.allSatisfy(topic -> assertThat(topic).matches("[A-Za-z0-9_-]{1,32}"));
	}

	private static ClaimedNotification notification(long id, String type) {
		return notification(id, type, null);
	}

	private static ClaimedNotification notification(long id, String type, @Nullable LocalDate studyDay) {
		return new ClaimedNotification(id, type, "WEB_PUSH", 7, 3L, studyDay, "{}", 0, NOW.plusSeconds(60), NOW);
	}

}
