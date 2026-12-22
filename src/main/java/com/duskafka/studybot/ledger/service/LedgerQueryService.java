package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.ledger.LedgerEntryType;
import com.duskafka.studybot.ledger.persistence.LedgerEntry;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository.EntrySum;
import com.duskafka.studybot.ledger.service.LedgerView.FormerMember;
import com.duskafka.studybot.ledger.service.LedgerView.MemberBalance;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyMemberHistory;
import com.duskafka.studybot.study.StudyPenalties;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 원장 조회와 잔액 (S20 만들 것 5·6, R12). 스터디의 모든 멤버가 모두의 잔액·줄·메모를 본다 (사람이 정함, 2026-12-21 S20 세션 "모든 멤버가
 * 모두 봄"). 쿼리는 멤버 수나 줄 수와 상관없이 정해진 수만큼이고, 모두 스터디 ID로 범위를 묶는다 (api.md 4.5).
 */
@Service
@RequiredArgsConstructor
public class LedgerQueryService {

	static final String MEMBER_NOT_FOUND_DETAIL = "이 스터디의 멤버를 찾을 수 없어요.";

	private final LedgerEntryRepository entries;

	private final StudyAccess studyAccess;

	private final StudyPenalties studyPenalties;

	private final UserDirectory userDirectory;

	private final LedgerLines ledgerLines;

	/**
	 * 스터디의 원장. 잔액은 페이지와 상관없이 모든 줄의 합이다.
	 *
	 * <p>기수·줄·합계를 한 스냅샷에서 읽도록 {@code REPEATABLE_READ}로 읽는다. 문장마다 새 스냅샷이면 그사이 생긴 기수의 줄을 만나거나 잔액과 줄이
	 * 서로 어긋날 수 있다 ({@code StudyDayStatusService}와 같은 이유, CodeRabbit PR #115 리뷰).
	 *
	 * @param viewerId 보는 사람. 지금 멤버가 아니면 404
	 * @param userId 이 사람의 잔액과 줄만. 없으면 모두. 이 스터디의 멤버였던 적이 없는 사람이면 404
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public LedgerView view(long studyId, long viewerId, @Nullable Long userId, int page, int size) {
		boolean owner = this.studyAccess.requireMember(studyId, viewerId).isOwner();
		List<StudyMemberHistory> members = this.studyAccess.membersEver(studyId);
		if (userId != null && members.stream().noneMatch(member -> member.userId() == userId)) {
			throw new NotFoundException(MEMBER_NOT_FOUND_DETAIL);
		}
		List<SeasonPenalty> seasons = this.studyPenalties.seasonsOf(studyId);
		PageRequest pageable = PageRequest.of(page, size);
		Page<LedgerEntry> found = userId == null ? this.entries.findByStudyIdOrderByIdDesc(studyId, pageable)
				: this.entries.findByStudyIdAndUserIdOrderByIdDesc(studyId, userId, pageable);
		Map<Long, List<EntrySum>> sums = this.entries.sumByUserSeasonAndType(studyId)
			.stream()
			.collect(Collectors.groupingBy(EntrySum::getUserId));
		return new LedgerView(studyId, seasons, balances(members, seasons, sums, userId),
				owner ? formerMembersWithoutEntries(members, sums) : List.of(), new PageImpl<>(this.ledgerLines.of(found.getContent(), seasons), pageable, found.getTotalElements()));
	}

	private List<FormerMember> formerMembersWithoutEntries(List<StudyMemberHistory> members,
			Map<Long, List<EntrySum>> sums) {
		return this.userDirectory
			.profilesOf(members.stream()
				.filter(member -> !member.active() && !sums.containsKey(member.userId()))
				.map(StudyMemberHistory::userId)
				.toList())
			.stream()
			.map(profile -> new FormerMember(profile.userId(), profile.login()))
			.toList();
	}

	private List<MemberBalance> balances(List<StudyMemberHistory> members, List<SeasonPenalty> seasons,
			Map<Long, List<EntrySum>> sums, @Nullable Long userId) {
		List<StudyMemberHistory> shown = members.stream()
			.filter(member -> userId == null ? member.active() || sums.containsKey(member.userId())
					: member.userId() == userId)
			.toList();
		Map<Long, UserProfile> profiles = this.userDirectory
			.profilesOf(shown.stream().map(StudyMemberHistory::userId).toList())
			.stream()
			.collect(Collectors.toMap(UserProfile::userId, Function.identity()));
		List<PenaltyType> startedTypes = seasons.stream()
			.filter(SeasonPenalty::started)
			.map(SeasonPenalty::penaltyType)
			.distinct()
			.toList();
		return shown.stream().map(member -> {
			UserProfile profile = profiles.get(member.userId());
			if (profile == null) {
				throw new IllegalStateException("멤버십의 사용자가 없어요: " + member.userId());
			}
			return MemberBalance.of(member.userId(), profile.login(), profile.avatarUrl(), member.active(), startedTypes,
					seasonBalances(seasons, sums.getOrDefault(member.userId(), List.of())));
		}).toList();
	}

	private static List<SeasonBalance> seasonBalances(List<SeasonPenalty> seasons, List<EntrySum> sums) {
		Map<Long, Map<LedgerEntryType, Long>> bySeason = sums.stream()
			.collect(Collectors.groupingBy(EntrySum::getSeasonId,
					Collectors.toMap(EntrySum::getEntryType, EntrySum::getTotal)));
		return seasons.stream()
			.filter(season -> bySeason.containsKey(season.seasonId()))
			.map(season -> SeasonBalance.of(season.seasonId(), season.penaltyType(), bySeason.get(season.seasonId())))
			.toList();
	}

}
