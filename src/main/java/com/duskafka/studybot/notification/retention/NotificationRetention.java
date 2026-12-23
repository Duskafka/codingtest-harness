package com.duskafka.studybot.notification.retention;

import com.duskafka.studybot.notification.persistence.NotificationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 알림 기록 보관 기간 (security.md 9.8 '알림 기록 만든 뒤 90일', data-model 4.3 '알림 테이블', S15 만들 것 8, 사람이 정함 2026-11-29
 * "90일 뒤 삭제"). 만든 지({@code created_at}) 90일이 지난 행을 지운다. 받는 사람이 탈퇴했는지, 상태가 무엇인지와 상관없다.
 *
 * <p>{@code dedupe_key}는 날·규칙·리비전 단위라 90일 지난 키가 다시 만들어지는 경로가 없다. 그래서 행을 지워도 같은 알림이 다시 생기지 않는다.
 *
 * <p>{@value #BATCH_SIZE}행씩 나눠 각각 트랜잭션으로 지운다. 오래 쌓였다가 처음 돌 때도 알림 테이블을 오래 잠그지 않는다.
 */
@Component
public class NotificationRetention {

	/** 보관 기간. 이보다 오래된 주의 알림 지표는 계산할 수 없다 (S24). */
	public static final Duration RETENTION = Duration.ofDays(90);

	static final int BATCH_SIZE = 500;

	private final NotificationRepository notificationRepository;

	private final TransactionTemplate transaction;

	private final Clock clock;

	NotificationRetention(NotificationRepository notificationRepository, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.notificationRepository = notificationRepository;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** @return 이번에 지운 행 수 */
	int deleteExpired() {
		Instant createdBefore = this.clock.instant().minus(RETENTION);
		int total = 0;
		while (true) {
			int deleted = Objects.requireNonNull(this.transaction
				.execute(status -> this.notificationRepository.deleteCreatedBefore(createdBefore, BATCH_SIZE)));
			total += deleted;
			if (deleted < BATCH_SIZE) {
				return total;
			}
		}
	}

}
