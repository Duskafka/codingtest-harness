package com.duskafka.studybot.ledger.persistence;

import com.duskafka.studybot.ledger.LedgerEntryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * 원장 한 줄 (data-model.md 4.3 {@code penalty_ledger}, R10, S20). 읽기 전용이다: 추가만 하는 원장이라 고치거나 지우는 길을 두지 않는다
 * (5.11). 새 줄은 {@link LedgerEntryRepository#insertIfAbsent}로만 넣는다. 계정 삭제가 당사자 줄의 메모를 지우는 것만 예외다
 * ({@link LedgerEntryRepository#eraseMemosAbout}).
 */
@Entity
@Immutable
@Table(name = "penalty_ledger")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LedgerEntry {

	@Id
	private Long id;

	@Column(name = "study_id", nullable = false)
	private Long studyId;

	@Column(name = "season_id", nullable = false)
	private Long seasonId;

	/** 벌금·납부·보증금·환급의 당사자. */
	@Column(name = "user_id", nullable = false)
	private Long userId;

	@Enumerated(EnumType.STRING)
	@Column(name = "entry_type", nullable = false)
	private LedgerEntryType entryType;

	/** 원 단위 정수. 방장 기록은 음수(정정)일 수 있다. */
	@Column(name = "amount", nullable = false)
	private int amount;

	/** 판정에서 나온 줄(CHARGE·REVERSAL)의 멤버 일. */
	@Column(name = "member_day_id")
	private @Nullable Long memberDayId;

	@Column(name = "memo")
	private @Nullable String memo;

	/** 방장 기록을 적은 사람. 서비스가 남긴 줄은 비어 있다. */
	@Column(name = "created_by")
	private @Nullable Long createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "idempotency_key", nullable = false)
	private String idempotencyKey;

}
