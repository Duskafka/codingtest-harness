package com.duskafka.studybot.ledger;

import com.duskafka.studybot.study.StudyMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * 주간 정산 스냅샷을 새로 남겼다 (S21 만들 것 3, 5.8 {@code WEEKLY_SETTLEMENT}). 스냅샷을 넣은 트랜잭션 안에서 발행하고, 이미 있었으면 발행하지
 * 않는다. ledger → notification 화살표가 없어서(architecture.md 4.2) 받는 쪽(notification)이 같은 트랜잭션에서 알림 행을 넣는다 (결정 제안서
 * 010과 같은 방식). 그래서 스냅샷이 있다면 알림 행도 있다. 금액과 이름은 싣지 않는다.
 *
 * @param studyId 스터디 ID
 * @param studyName 스터디 이름 (알림 문구)
 * @param mode 스터디 모드. 혼자 쓰기는 공유가 없다 (R15)
 * @param ownerUserId 방장 사용자 ID
 * @param periodStart 그 주의 월요일
 * @param periodEnd 그 주의 일요일
 * @param nextSettleAt 다음 주간 정산을 만들기 시작하는 시각. 그 뒤에는 이 정산을 알릴 까닭이 없다
 */
public record WeeklySettled(long studyId, String studyName, StudyMode mode, long ownerUserId, LocalDate periodStart,
		LocalDate periodEnd, Instant nextSettleAt) {

	public WeeklySettled {
		Objects.requireNonNull(studyName, "studyName");
		Objects.requireNonNull(mode, "mode");
		Objects.requireNonNull(periodStart, "periodStart");
		Objects.requireNonNull(periodEnd, "periodEnd");
		Objects.requireNonNull(nextSettleAt, "nextSettleAt");
	}

}
