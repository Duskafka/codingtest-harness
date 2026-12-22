package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.ledger.persistence.LedgerEntry;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 방장이 기록하려는 원장 줄 하나 ({@link LedgerEntryService#record}).
 *
 * @param userId 납부·보증금·환급의 당사자
 * @param seasonId 어느 기수의 기록인지
 * @param type 종류
 * @param amount 금액(원). 음수면 잘못 적은 기록의 정정이다
 * @param memo 메모. 앞뒤 공백을 떼고, 남는 글자가 없으면 {@code null}이다
 */
public record NewLedgerEntry(long userId, long seasonId, OwnerEntryType type, int amount, @Nullable String memo) {

	public NewLedgerEntry {
		Objects.requireNonNull(type, "type");
		memo = memo == null || memo.isBlank() ? null : memo.strip();
	}

	/** 이미 있는 줄이 같은 스터디에서 같은 사람이 보낸 같은 내용인지. 다르면 키를 다른 일에 다시 쓴 것이다. */
	boolean matches(LedgerEntry entry, long studyId, long recordedBy) {
		return entry.getStudyId() == studyId && entry.getSeasonId() == this.seasonId && entry.getUserId() == this.userId
				&& entry.getEntryType() == this.type.entryType() && entry.getAmount() == this.amount
				&& Objects.equals(entry.getMemo(), this.memo) && Objects.equals(entry.getCreatedBy(), recordedBy);
	}

}
