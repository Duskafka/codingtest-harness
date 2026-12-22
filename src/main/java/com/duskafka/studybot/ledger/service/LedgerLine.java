package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.ledger.LedgerEntryType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 화면에 보여 줄 원장 한 줄 (S20 원장 조회).
 *
 * @param entryId 원장 줄 ID
 * @param userId 당사자
 * @param login 당사자의 GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
 * @param seasonId 기수 행 ID
 * @param seasonSeq 기수 번호
 * @param type 종류
 * @param amount 금액(원)
 * @param studyDay 벌금·정정이면 판정한 스터디 일. 방장 기록이면 {@code null}
 * @param memo 메모
 * @param recordedBy 기록한 방장의 로그인 이름. 서비스가 남긴 줄이면 {@code null}
 * @param createdAt 기록한 시각
 */
public record LedgerLine(long entryId, long userId, String login, long seasonId, int seasonSeq, LedgerEntryType type,
		int amount, @Nullable LocalDate studyDay, @Nullable String memo, @Nullable String recordedBy, Instant createdAt) {

	public LedgerLine {
		Objects.requireNonNull(login, "login");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(createdAt, "createdAt");
	}

}
