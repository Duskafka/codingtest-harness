package com.duskafka.studybot.github.push;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 하루에 남기는 push 원본의 크기를 겹친 처리에서도 맞게 센다 (S18 후속, PR #213 리뷰). */
class StoredPushPayloadsTest {

	private static final long USER = 7L;

	private static final Instant BEFORE_MIDNIGHT = Instant.parse("2026-11-20T23:59:59Z");

	private static final Instant AFTER_MIDNIGHT = Instant.parse("2026-11-21T00:00:01Z");

	private final WebhookInboxRepository inbox = mock(WebhookInboxRepository.class);

	@Test
	@DisplayName("S18 후속: 같은 사람의 push 둘이 자정(UTC) 앞뒤로 겹쳐도, 다음 날 것으로 센 크기가 사라지지 않는다")
	void overlappingPushesAroundMidnightAreBothCounted() {
		when(inbox.findStoredPayloadBytes(anyLong())).thenReturn(Optional.of(600_000));
		HookedClock clock = new HookedClock(BEFORE_MIDNIGHT);
		StoredPushPayloads payloads = new StoredPushPayloads(inbox, clock);
		Thread afterMidnight = new Thread(() -> payloads.keepWithinDailyLimit(USER, 2));
		// 첫 push가 자정 전 시각을 읽은 바로 뒤에 둘째 push를 자정 뒤로 처리한다. 시각을 읽고 세는 것이 한 덩어리면 둘째는 첫째가 끝날 때까지 기다린다
		clock.afterFirstRead(() -> {
			clock.set(AFTER_MIDNIGHT);
			afterMidnight.start();
			join(afterMidnight, Duration.ofMillis(500));
		});

		payloads.keepWithinDailyLimit(USER, 1);
		join(afterMidnight, Duration.ofSeconds(10));
		payloads.keepWithinDailyLimit(USER, 3);

		verify(inbox, never()).clearPayload(1);
		verify(inbox, never()).clearPayload(2);
		verify(inbox).clearPayload(3);
	}

	private static void join(Thread thread, Duration atMost) {
		try {
			thread.join(atMost);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	/** 처음 읽은 바로 뒤에 한 번 다른 일을 끼우는 시계. */
	private static final class HookedClock extends Clock {

		private final AtomicReference<Instant> now;

		private final AtomicReference<Runnable> hook = new AtomicReference<>();

		HookedClock(Instant now) {
			this.now = new AtomicReference<>(now);
		}

		void afterFirstRead(Runnable action) {
			this.hook.set(action);
		}

		void set(Instant instant) {
			this.now.set(instant);
		}

		@Override
		public Instant instant() {
			Instant read = this.now.get();
			Runnable action = this.hook.getAndSet(null);
			if (action != null) {
				action.run();
			}
			return read;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}

	}

}
