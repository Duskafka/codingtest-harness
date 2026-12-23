package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.notification.discord.DiscordClient;
import com.duskafka.studybot.notification.discord.DiscordMessage;
import com.duskafka.studybot.notification.discord.DiscordPostResult;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.notification.ops.OpsAlertQueue.Claimed;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 운영 알림을 운영 채널(디스코드)로 보낸다 (S24 만들 것 3, infra.md 9.9, 결정 제안서 019). 스케줄은 {@link OpsAlertSchedule}이 건다.
 *
 * <p>밀린 알림은 메시지 하나로 묶는다. 한꺼번에 수십 건이 생겨도 채널을 덮거나 디스코드 요청 한도에 걸리지 않게 한다. 결과를 남기기 전에 죽으면 잠금이
 * 만료된 뒤 다시 보내니, 드물게 같은 알림이 두 번 갈 수 있다 (사용자 알림과 같은 '적어도 한 번', 5.8).
 *
 * <p>일시 실패(429·5xx·연결 실패)는 사용자 알림과 같은 백오프로 다시 보낸다. 웹훅이 지워졌거나(404) 토큰이 무효면(401·403) 다시 보내도 같아
 * 그만두고 ERROR 로그를 남긴다. 운영 채널이 막힌 것이라 채널로는 알릴 수 없다. 그래서 지표 화면에 보내지 못한 수를 보여 준다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class OpsAlertDispatcher {

	/** 메시지 하나에 묶는 수. 한 줄이 200자까지라 디스코드 임베드 본문 한도(4096자)를 넘지 않는다. */
	static final int BATCH_SIZE = 20;

	static final Duration LOCK_DURATION = Duration.ofMinutes(2);

	private static final int COLOR = 0xD64545;

	private final OpsAlertQueue queue;

	private final OpsChannel channel;

	private final DiscordClient discord;

	private final Clock clock;

	/** @return 가져간 알림 수 */
	int run() {
		Instant now = this.clock.instant();
		int released = this.queue.releaseExpiredLocks(now);
		if (released > 0) {
			log.warn("잠금이 만료된 발송 중 운영 알림 {}개를 발송 대기로 되돌렸어요", released);
		}
		// DB 정밀도(마이크로초)로 자른다. 잠금 만료 시각이 이 발송기의 소유 표시라 저장된 값과 같아야 한다 (NotificationDispatcher와 같음).
		Instant lockedUntil = now.plus(LOCK_DURATION).truncatedTo(ChronoUnit.MICROS);
		List<Claimed> alerts = this.queue.claim(now, lockedUntil, BATCH_SIZE);
		if (!alerts.isEmpty()) {
			send(alerts, lockedUntil, now);
		}
		return alerts.size();
	}

	private void send(List<Claimed> alerts, Instant lockedUntil, Instant now) {
		String lines = alerts.stream().map(alert -> "• " + alert.message()).collect(Collectors.joining("\n"));
		DiscordPostResult result = this.discord.post(this.channel.webhook(),
				new DiscordMessage("studybot 운영 알림 " + alerts.size() + "건", lines, null, COLOR));
		switch (result) {
			case DiscordPostResult.Delivered delivered -> this.queue.markSent(alerts, lockedUntil, now);
			case DiscordPostResult.Gone gone -> giveUp(alerts, lockedUntil, gone.reason());
			case DiscordPostResult.Rejected rejected -> giveUp(alerts, lockedUntil, rejected.reason());
			case DiscordPostResult.Retry retry -> {
				for (Claimed alert : alerts) {
					Duration delay = retry.retryAfter() != null ? retry.retryAfter()
							: NotificationDispatcher.backoff(alert.attempts() + 1);
					this.queue.retryLater(alert, lockedUntil, now.plus(delay), retry.reason());
				}
			}
		}
	}

	private void giveUp(List<Claimed> alerts, Instant lockedUntil, String reason) {
		this.queue.markFailed(alerts, lockedUntil, reason);
		log.error("운영 채널로 알림을 보내지 못해 그만둬요. 운영 채널 웹훅을 확인하세요: reason={}, alerts={}", reason,
				alerts.stream().map(Claimed::id).toList());
	}

}
