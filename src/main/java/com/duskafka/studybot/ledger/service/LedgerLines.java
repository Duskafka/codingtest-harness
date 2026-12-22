package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.ledger.JudgedDays;
import com.duskafka.studybot.ledger.persistence.LedgerEntry;
import com.duskafka.studybot.study.SeasonPenalty;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 원장 줄에 이름·기수 번호·스터디 일을 붙여 화면용으로 바꾼다. 줄 수와 상관없이 사용자와 멤버 일을 한 번씩만 조회한다. */
@Component
@RequiredArgsConstructor
class LedgerLines {

	private final UserDirectory userDirectory;

	private final JudgedDays judgedDays;

	/** @param seasons 줄이 속한 스터디의 모든 기수 */
	List<LedgerLine> of(Collection<LedgerEntry> entries, List<SeasonPenalty> seasons) {
		Map<Long, String> logins = this.userDirectory
			.profilesOf(entries.stream()
				.flatMap(entry -> Stream.of(entry.getUserId(), entry.getCreatedBy()))
				.filter(Objects::nonNull)
				.collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(UserProfile::userId, UserProfile::login));
		Map<Long, LocalDate> studyDays = this.judgedDays.studyDaysOf(
				entries.stream().map(LedgerEntry::getMemberDayId).filter(Objects::nonNull).collect(Collectors.toSet()));
		Map<Long, Integer> seqs = seasons.stream().collect(Collectors.toMap(SeasonPenalty::seasonId, SeasonPenalty::seq));
		return entries.stream()
			.map(entry -> new LedgerLine(entry.getId(), entry.getUserId(), required(logins, entry.getUserId()),
					entry.getSeasonId(), required(seqs, entry.getSeasonId()), entry.getEntryType(), entry.getAmount(),
					find(studyDays, entry.getMemberDayId()), entry.getMemo(), find(logins, entry.getCreatedBy()),
					entry.getCreatedAt()))
			.toList();
	}

	private static <T> T required(Map<Long, T> values, long id) {
		return Objects.requireNonNull(values.get(id), () -> "원장 줄이 가리키는 행이 없어요: " + id);
	}

	private static <T> @Nullable T find(Map<Long, T> values, @Nullable Long id) {
		return id == null ? null : values.get(id);
	}

}
