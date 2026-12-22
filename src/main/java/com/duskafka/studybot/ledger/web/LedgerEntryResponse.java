package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.ledger.LedgerEntryType;
import com.duskafka.studybot.ledger.service.LedgerLine;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 원장 한 줄 (S20).
 *
 * @param id 원장 줄 ID
 * @param userId 당사자
 * @param login 당사자의 GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
 * @param seasonId 기수 ID
 * @param seasonSeq 기수 번호
 * @param entryType {@code CHARGE}(벌금) / {@code REVERSAL}(벌금 되돌림) / {@code PAYMENT}(납부) / {@code DEPOSIT}(보증금 받음) /
 * {@code REFUND}(환급함)
 * @param amount 금액(원). 방장 기록이 음수면 정정이다
 * @param studyDay 벌금·되돌림이면 판정한 스터디 일. 방장 기록이면 {@code null}
 * @param memo 메모. 없으면 {@code null}
 * @param recordedBy 기록한 방장의 로그인 이름. 서비스가 남긴 줄이면 {@code null}
 * @param createdAt 기록한 시각
 */
record LedgerEntryResponse(long id, long userId, String login, long seasonId, int seasonSeq, LedgerEntryType entryType,
		int amount, @Nullable LocalDate studyDay, @Nullable String memo, @Nullable String recordedBy, Instant createdAt) {

	static LedgerEntryResponse from(LedgerLine line) {
		return new LedgerEntryResponse(line.entryId(), line.userId(), line.login(), line.seasonId(), line.seasonSeq(),
				line.type(), line.amount(), line.studyDay(), line.memo(), line.recordedBy(), line.createdAt());
	}

}
