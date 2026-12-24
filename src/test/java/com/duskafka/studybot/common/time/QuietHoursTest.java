package com.duskafka.studybot.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 방해 금지 시간 (S28 만들 것 2). 시작은 포함하고 끝은 뺀다. 시작이 끝보다 늦으면 자정을 넘긴다. 시각은 넘겨받은 시간대(알림이 속한 스터디의 시간대)의
 * 벽시계로 센다.
 */
class QuietHoursTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	private static QuietHours quiet(String start, String end) {
		return new QuietHours(LocalTime.parse(start), LocalTime.parse(end));
	}

	private static Instant at(String offsetDateTime) {
		return OffsetDateTime.parse(offsetDateTime).toInstant();
	}

	@ParameterizedTest(name = "{0}~{1}, 지금 {2} → {3}")
	@CsvSource({
			// 하루 안에서 끝난다
			"21:00, 22:30, 2026-11-20T20:59:59,", "21:00, 22:30, 2026-11-20T21:00:00, 2026-11-20T22:30:00",
			"21:00, 22:30, 2026-11-20T22:29:59, 2026-11-20T22:30:00", "21:00, 22:30, 2026-11-20T22:30:00,",
			// 자정을 넘긴다
			"23:00, 07:00, 2026-11-20T22:59:59,", "23:00, 07:00, 2026-11-20T23:00:00, 2026-11-21T07:00:00",
			"23:00, 07:00, 2026-11-20T23:59:59, 2026-11-21T07:00:00",
			"23:00, 07:00, 2026-11-21T00:00:00, 2026-11-21T07:00:00",
			"23:00, 07:00, 2026-11-21T06:59:59, 2026-11-21T07:00:00", "23:00, 07:00, 2026-11-21T07:00:00,",
			"23:00, 07:00, 2026-11-20T12:00:00,",
			// 자정에 끝나거나 시작한다
			"22:00, 00:00, 2026-11-20T23:59:59, 2026-11-21T00:00:00", "22:00, 00:00, 2026-11-21T00:00:00,",
			"00:00, 06:00, 2026-11-20T23:59:59,", "00:00, 06:00, 2026-11-21T00:00:00, 2026-11-21T06:00:00" })
	@DisplayName("S28: 방해 금지 시간 안이면 끝나는 시각을, 아니면 빈 값을 준다. 시작은 포함하고 끝은 뺀다. 자정을 넘길 수 있다")
	void endsAfterNow(String start, String end, LocalDateTime now, @Nullable LocalDateTime expectedEnd) {
		Optional<Instant> found = quiet(start, end).endAfter(now.atZone(SEOUL).toInstant(), SEOUL);

		assertThat(found)
			.isEqualTo(Optional.ofNullable(expectedEnd).map(value -> value.atZone(SEOUL).toInstant()));
	}

	@Test
	@DisplayName("S28: 같은 순간도 시간대가 다르면 답이 다르다 (서울 22:30은 뉴욕 08:30)")
	void dependsOnTheZone() {
		QuietHours quiet = quiet("22:00", "23:00");
		Instant now = at("2026-11-20T22:30:00+09:00");

		assertThat(quiet.endAfter(now, SEOUL)).contains(at("2026-11-20T23:00:00+09:00"));
		assertThat(quiet.endAfter(now, NEW_YORK)).isEmpty();
	}

	@ParameterizedTest(name = "{0}~{1}, 지금 {2} → {3}")
	@CsvSource({
			// 2026-03-08 02:00에 03:00으로 건너뛴다. 끝(02:30)이 없는 시각이면 건너뛴 순간에 끝난다
			"23:00, 02:30, 2026-03-07T23:30:00-05:00, 2026-03-08T03:00:00-04:00",
			"23:00, 02:30, 2026-03-08T01:59:59-05:00, 2026-03-08T03:00:00-04:00",
			// 시작(02:30)이 없는 시각이면 건너뛴 뒤의 03:00부터 방해 금지다
			"02:30, 05:00, 2026-03-08T03:00:00-04:00, 2026-03-08T05:00:00-04:00",
			// 2026-11-01 02:00에 01:00으로 돌아간다. 끝(01:30)이 두 번 오면 먼저 오는 것에 끝난다
			"23:00, 01:30, 2026-10-31T23:30:00-04:00, 2026-11-01T01:30:00-04:00",
			"23:00, 01:30, 2026-11-01T01:29:59-04:00, 2026-11-01T01:30:00-04:00",
			// 돌아간 뒤의 01:10도 벽시계로는 방해 금지라 두 번째 01:30까지다
			"23:00, 01:30, 2026-11-01T01:10:00-05:00, 2026-11-01T01:30:00-05:00",
			"23:00, 07:00, 2026-10-31T23:30:00-04:00, 2026-11-01T07:00:00-05:00" })
	@DisplayName("S28: 서머타임이 바뀌는 날에도 끝나는 시각은 늘 지금보다 뒤이고, 그때는 방해 금지가 아니다 (뉴욕)")
	void endsAcrossDaylightSavingChanges(String start, String end, String now, String expectedEnd) {
		QuietHours quiet = quiet(start, end);

		Instant found = quiet.endAfter(at(now), NEW_YORK).orElseThrow();

		assertThat(found).isEqualTo(at(expectedEnd)).isAfter(at(now));
		assertThat(quiet.endAfter(found, NEW_YORK)).isEmpty();
	}

	@Test
	@DisplayName("S28: 시작과 끝이 같으면 하루 종일인지 꺼짐인지 알 수 없어 만들 수 없다")
	void rejectsSameStartAndEnd() {
		assertThatIllegalArgumentException().isThrownBy(() -> quiet("23:00", "23:00"));
	}

}
