package com.duskafka.studybot.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.Objects;
import java.util.Optional;

/**
 * 방해 금지 시간 (S28 만들 것 2). 시작은 포함하고 끝은 뺀다. 시작이 끝보다 늦으면 자정을 넘긴다 (예: 23:00~07:00). 시작과 끝이 같으면 하루 종일인지 꺼짐인지 알 수
 * 없어 만들 수 없다.
 *
 * <p>시각은 부르는 쪽이 준 시간대의 벽시계로 센다. 방해 금지 시간은 그 알림이 속한 스터디의 시간대로 센다 (사용자 시간대는 받지 않음, S28 '만들지 않을 것').
 *
 * @param start 시작 시각
 * @param end 끝나는 시각
 */
public record QuietHours(LocalTime start, LocalTime end) {

	public QuietHours {
		Objects.requireNonNull(start, "start");
		Objects.requireNonNull(end, "end");
		if (start.equals(end)) {
			throw new IllegalArgumentException("방해 금지 시간의 시작과 끝은 달라야 해요: " + start);
		}
	}

	/**
	 * {@code now}가 방해 금지 시간이면 그것이 끝나는 시각, 아니면 빈 값. 끝나는 시각은 늘 {@code now}보다 뒤다.
	 *
	 * <p>서머타임이 바뀌는 날에 끝나는 시각이 건너뛰어 없으면 건너뛴 순간에, 두 번 오면 먼저 오는 것에 끝난다 ({@link StudyCalendar#boundaryOf}와 같은
	 * 방식). 시계가 돌아간 뒤에 물으면 남은 것은 두 번째뿐이라 두 번째 것이다.
	 */
	public Optional<Instant> endAfter(Instant now, ZoneId zone) {
		ZonedDateTime local = now.atZone(zone);
		LocalTime time = local.toLocalTime();
		if (!contains(time)) {
			return Optional.empty();
		}
		LocalDate endDay = time.isBefore(this.end) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
		LocalDateTime endAt = endDay.atTime(this.end);
		ZoneOffsetTransition transition = zone.getRules().getTransition(endAt);
		if (transition != null && transition.isGap()) {
			return Optional.of(transition.getInstant());
		}
		// 두 번 오는 시각이면 지금과 오프셋이 같은 쪽이다. 시계가 돌아가기 전에는 먼저 오는 것, 돌아간 뒤에는 두 번째 것이다
		return Optional.of(ZonedDateTime.ofLocal(endAt, zone, local.getOffset()).toInstant());
	}

	private boolean contains(LocalTime time) {
		if (this.start.isBefore(this.end)) {
			return !time.isBefore(this.start) && time.isBefore(this.end);
		}
		return !time.isBefore(this.start) || time.isBefore(this.end);
	}

}
