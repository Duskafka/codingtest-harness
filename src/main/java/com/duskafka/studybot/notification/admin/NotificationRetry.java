package com.duskafka.studybot.notification.admin;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.notification.admin.NotificationStatusQuery.NotificationStatusItem;
import com.duskafka.studybot.notification.outbox.NotificationStatus;
import com.duskafka.studybot.notification.persistence.NotificationRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실패한 알림을 다시 보낸다 (5.17, S24 만들 것 4). 사람이 정함 (2026-12-23 S24 세션 "FAILED이고 만료 전만"): 한 건씩이고, 만료된 알림은 틀린 정보가
 * 되니 되돌리지 않는다.
 */
@Component
@RequiredArgsConstructor
class NotificationRetry {

	static final String NOT_FAILED = "NOTIFICATION_NOT_FAILED";

	static final String EXPIRED = "NOTIFICATION_EXPIRED";

	private static final String NOT_FOUND_DETAIL = "알림을 찾을 수 없어요.";

	private final NotificationRepository notifications;

	private final NotificationStatusQuery query;

	private final Clock clock;

	/**
	 * 발송 대기로 되돌린다. 발송기가 다음 실행에서 보낸다. 상태는 조건부 UPDATE로 바꿔 두 번 눌러도 한 번만 되돌린다.
	 *
	 * @return 되돌린 알림의 상태
	 */
	@Transactional
	NotificationStatusItem retry(long id) {
		int updated = this.notifications.retryFailed(id, this.clock.instant());
		NotificationStatusItem item = this.query.findOne(id).orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
		if (updated == 1) {
			return item;
		}
		if (!NotificationStatus.FAILED.name().equals(item.status())) {
			throw new ConflictException(NOT_FAILED, "실패한 알림만 다시 보낼 수 있어요.");
		}
		throw new ConflictException(EXPIRED, "보낼 수 있는 시각이 지난 알림이라 다시 보낼 수 없어요.");
	}

}
