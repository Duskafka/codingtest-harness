package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.ledger.service.NewLedgerEntry;
import com.duskafka.studybot.ledger.service.OwnerEntryType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 방장의 원장 기록 요청 (S20 만들 것 4).
 *
 * @param userId 납부·보증금·환급의 당사자. 이 스터디의 멤버이거나 멤버였던 사람
 * @param seasonId 어느 기수의 기록인지. 이미 시작한 기수여야 한다
 * @param entryType {@code PAYMENT}(벌금 방식 기수), {@code DEPOSIT}·{@code REFUND}(보증금 방식 기수)
 * @param amount 금액. 0이 아닌 원 단위 정수, ±{@value #MAX_AMOUNT}원까지. 음수는 잘못 적은 기록의 정정이고 메모가 있어야 한다
 * @param memo 메모 (선택). {@value #MAX_MEMO}자까지
 */
record LedgerEntryRequest(@NotNull Long userId, @NotNull Long seasonId, @NotNull OwnerEntryType entryType,
		@NotNull @Min(-MAX_AMOUNT) @Max(MAX_AMOUNT) @JsonDeserialize(using = WonDeserializer.class) Integer amount,
		@Nullable @Size(max = MAX_MEMO) @Pattern(regexp = NO_NUL) String memo) {

	/** 한 줄의 최대 금액(원). 자릿수를 잘못 적는 실수를 막는다 (S20 PR 판단 기록). */
	static final int MAX_AMOUNT = 10_000_000;

	static final int MAX_MEMO = 200;

	/** PostgreSQL의 TEXT에 넣을 수 없는 NUL 문자를 거절한다. */
	private static final String NO_NUL = "[^\\x00]*";

	NewLedgerEntry toNewEntry() {
		return new NewLedgerEntry(this.userId, this.seasonId, this.entryType, this.amount, this.memo);
	}

}
