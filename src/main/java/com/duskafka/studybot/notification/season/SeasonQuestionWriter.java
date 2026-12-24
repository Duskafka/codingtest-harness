package com.duskafka.studybot.notification.season;

import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.notification.outbox.NotificationOutbox;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewWebPush;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.notification.outbox.PushMessage;
import com.duskafka.studybot.study.StudyContinuations;
import com.duskafka.studybot.study.StudyContinuations.DueQuestion;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스터디 하나의 이어가기 질문을 한 트랜잭션으로 만든다 (S27 만들 것 1).
 *
 * <p>스터디 행을 잠그지 않는다. 그새 답하거나 나간 멤버는 발송 직전 재확인이 거른다 ({@link StudyContinuations#isStillAsked}). 알림을 넣으면 받는
 * 사람의 행을 {@code FOR KEY SHARE}로 잡으니, 스터디 행까지 잡고 있으면 계정 삭제와 서로 기다릴 수 있다 (결정 제안서 011).
 */
@Component
@RequiredArgsConstructor
class SeasonQuestionWriter {

	private final StudyContinuations continuations;

	private final NotificationOutbox outbox;

	/** @return 새로 넣은 알림 수 */
	@Transactional
	public int ask(long studyId) {
		return this.continuations.due(studyId).map(this::add).orElse(0);
	}

	private int add(DueQuestion due) {
		Map<String, Long> userByKey = new LinkedHashMap<>();
		due.userIds()
			.forEach(userId -> userByKey.put(NotificationOutbox.seasonContinueKey(due.studyId(), due.seasonSeq(), userId),
					userId));
		userByKey.keySet().removeAll(this.outbox.alreadyAdded(userByKey.keySet()));
		PushMessage message = new PushMessage(NotificationType.SEASON_CONTINUE.name(), due.studyName(),
				bodyOf(due.lastDay()), PublicLinks.seasonPath(due.studyId()));
		int created = 0;
		for (Map.Entry<String, Long> entry : userByKey.entrySet()) {
			boolean added = this.outbox.addWebPush(new NewWebPush(NotificationType.SEASON_CONTINUE, due.studyId(),
					entry.getValue(), due.lastDay(), entry.getKey(), message, due.closesAt()));
			created += added ? 1 : 0;
		}
		return created;
	}

	/** 답하지 않으면 이어간다는 것까지 적는다. 알림만 보고 지나쳐도 어떻게 되는지 알 수 있게 (R13). */
	private static String bodyOf(LocalDate lastDay) {
		return "이번 기수가 " + lastDay.getMonthValue() + "월 " + lastDay.getDayOfMonth()
				+ "일에 끝나요. 다음 기수도 이어갈지 골라 주세요. 답하지 않으면 이어가요";
	}

}
