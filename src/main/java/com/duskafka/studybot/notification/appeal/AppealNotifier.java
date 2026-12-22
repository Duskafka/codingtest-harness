package com.duskafka.studybot.notification.appeal;

import com.duskafka.studybot.appeal.AppealClosed;
import com.duskafka.studybot.appeal.AppealFiled;
import com.duskafka.studybot.appeal.ObjectionAccepted;
import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.notification.outbox.NotificationOutbox;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewWebPush;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.notification.outbox.PushMessage;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의가 들어오면 방장에게, 닫히면 신청자에게 {@code APPEAL} 웹 푸시를 만든다 (S22 만들 것 6, 5.8 '알림 종류'). 수동 인증 반대가 인정되면 그
 * 수동 인증을 낸 멤버에게도 만든다 (사람이 정함 2026-12-22 S22 세션 "인정됐을 때만").
 *
 * <p>appeal이 발행한 이벤트를 같은 트랜잭션에서 받아 행을 넣는다 (결정 제안서 010 방식, architecture.md 4.2 {@code notification → appeal}).
 * 그래서 이의와 알림이 함께 커밋되거나 함께 롤백된다. 방장이 신청자여도 신청 알림은 방장에게 간다 (5.8 표 그대로).
 *
 * <p>본문에 이름과 사유를 넣지 않는다. 푸시는 잠금 화면에 보이고 90일 동안 기록으로 남는다. 만료는 만든 뒤 7일이다: 방장의 결정 기한과 같다.
 */
@Component
@RequiredArgsConstructor
public class AppealNotifier {

	/** 이의 알림을 보낼 수 있는 시간. */
	static final Duration TIME_TO_LIVE = Duration.ofDays(7);

	static final String FILED_EVENT = "FILED";

	static final String DECIDED_EVENT = "DECIDED";

	static final String EXPIRED_EVENT = "EXPIRED";

	static final String OBJECTION_ACCEPTED_EVENT = "OBJECTION_ACCEPTED";

	private final NotificationOutbox outbox;

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(AppealFiled event) {
		add(event.appealId(), event.studyId(), event.studyName(), event.ownerUserId(), FILED_EVENT,
				"이의 1건이 들어왔어요. 7일 안에 결정해 주세요", event.filedAt());
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(AppealClosed event) {
		String body = switch (event.outcome()) {
			case ACCEPTED -> "신청한 이의가 인정됐어요";
			case REJECTED -> "신청한 이의가 기각됐어요";
			case EXPIRED -> "신청한 이의가 결정 없이 끝났어요. 판정은 그대로예요";
		};
		String keyEvent = event.outcome() == AppealClosed.Outcome.EXPIRED ? EXPIRED_EVENT : DECIDED_EVENT;
		add(event.appealId(), event.studyId(), event.studyName(), event.applicantUserId(), keyEvent, body,
				event.closedAt());
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(ObjectionAccepted event) {
		String body = event.turnedIntoFailure() ? "내 수동 인증에 대한 반대가 인정돼 판정이 실패로 바뀌었어요. 이의함에서 확인해 주세요"
				: "내 수동 인증에 대한 반대가 인정됐어요. 이의함에서 확인해 주세요";
		add(event.appealId(), event.studyId(), event.studyName(), event.targetUserId(), OBJECTION_ACCEPTED_EVENT, body,
				event.acceptedAt());
	}

	private void add(long appealId, long studyId, String studyName, long userId, String event, String body,
			Instant createdAt) {
		PushMessage message = new PushMessage(NotificationType.APPEAL.name(), studyName, body,
				PublicLinks.appealsPath(studyId));
		this.outbox.addWebPush(new NewWebPush(NotificationType.APPEAL, studyId, userId, null,
				NotificationOutbox.appealKey(appealId, event), message, createdAt.plus(TIME_TO_LIVE)));
	}

}
