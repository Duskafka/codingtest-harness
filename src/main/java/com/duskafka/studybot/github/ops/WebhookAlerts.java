package com.duskafka.studybot.github.ops;

import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlerts;
import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 웹훅 수신함과 누락 복구의 운영 알림 (S24 만들 것 3). 상태를 {@code DEAD}·{@code GAVE_UP}으로 바꾸는 트랜잭션 안에서 부른다. 상태만 바뀌고 알림이
 * 사라지는 일이 없다. 행과 GUID마다 하나라 여러 번 불러도 한 번만 알린다.
 */
@Component
@RequiredArgsConstructor
public class WebhookAlerts {

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(OpsWeek.ZONE);

	private final OpsAlerts alerts;

	/** 수신함 행이 더 자동으로 다시 시도하지 않는 것이 됐다. 관리자가 다시 처리할 수 있다. */
	public void dead(long inboxId, String deliveryId, String eventType) {
		dead(inboxId, deliveryId, eventType, "원인을 고친 뒤 다시 처리하세요");
	}

	/** 원본이 이미 지워져(R16) {@code DEAD}가 됐다. 관리자 재처리도 409 {@code INBOX_PAYLOAD_PURGED}라서 다시 처리하라고 하지 않는다. */
	public void deadWithoutPayload(long inboxId, String deliveryId, String eventType) {
		dead(inboxId, deliveryId, eventType, "원본을 지운 뒤라 다시 처리할 수 없어요");
	}

	private void dead(long inboxId, String deliveryId, String eventType, String whatToDo) {
		this.alerts.raise(OpsAlert.of(OpsAlertKind.INBOX_DEAD, String.valueOf(inboxId), "웹훅 처리 실패(DEAD): 수신함 " + inboxId
				+ ", GUID " + deliveryId + ", 이벤트 " + eventType + ". " + whatToDo + " (런북 webhook-replay)"));
	}

	/** 누락 복구가 이 전달의 재전송을 더 요청하지 않는다. */
	public void gaveUp(String deliveryGuid, String eventType, Instant originalDeliveredAt) {
		this.alerts.raise(OpsAlert.of(OpsAlertKind.RECOVERY_GAVE_UP, deliveryGuid,
				"웹훅 누락 복구 포기(GAVE_UP): GUID " + deliveryGuid + ", 이벤트 " + eventType + ", 원래 전달 "
						+ TIME.format(originalDeliveredAt) + "(서울). 3일 안이면 직접 재전송하세요 (런북 webhook-replay)"));
	}

}
