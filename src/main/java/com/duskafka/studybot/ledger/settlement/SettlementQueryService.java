package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.persistence.SettlementStore;
import com.duskafka.studybot.ledger.persistence.SettlementStore.StoredSettlement;
import com.duskafka.studybot.ledger.settlement.SettlementSnapshot.Change;
import com.duskafka.studybot.ledger.settlement.SettlementSnapshot.Member;
import com.duskafka.studybot.ledger.settlement.SettlementView.AmountChange;
import com.duskafka.studybot.ledger.settlement.SettlementView.MemberAmount;
import com.duskafka.studybot.study.StudyAccess;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정산 조회 (S21 만들 것 2). 저장한 스냅샷에 지금의 이름을 붙인다. 이름은 한 페이지에 쿼리 한 번으로 읽는다 (architecture.md 6장 ⑤).
 */
@Service
@RequiredArgsConstructor
public class SettlementQueryService {

	private final SettlementStore settlements;

	private final SettlementSnapshots snapshots;

	private final StudyAccess studyAccess;

	private final UserDirectory userDirectory;

	/**
	 * 스터디의 정산 한 페이지, 최근 것부터. 원장처럼 모든 멤버가 모두의 금액을 본다.
	 *
	 * @param viewerId 보는 사람. 지금 멤버가 아니면 404
	 */
	@Transactional(readOnly = true)
	public Page<SettlementView> page(long studyId, long viewerId, SettlementPeriod period, int page, int size) {
		this.studyAccess.requireMember(studyId, viewerId);
		PageRequest pageable = PageRequest.of(page, size);
		return new PageImpl<>(views(studyId, this.settlements.page(studyId, period, size, pageable.getOffset())), pageable,
				this.settlements.count(studyId, period));
	}

	/** 가장 최근 주간 정산. 권한 검사는 하지 않는다. */
	@Transactional(readOnly = true)
	public Optional<SettlementView> latestWeek(long studyId) {
		return this.settlements.latest(studyId, SettlementPeriod.WEEK).map(stored -> view(studyId, stored));
	}

	/** 그 주(월요일)의 주간 정산. 권한 검사는 하지 않는다. */
	@Transactional(readOnly = true)
	public Optional<SettlementView> week(long studyId, LocalDate periodStart) {
		return this.settlements.find(studyId, SettlementPeriod.WEEK, periodStart).map(stored -> view(studyId, stored));
	}

	/** 이날 시작한 기수의 정산. 권한 검사는 하지 않는다 (S27). */
	@Transactional(readOnly = true)
	public Optional<SettlementView> season(long studyId, LocalDate periodStart) {
		return this.settlements.find(studyId, SettlementPeriod.SEASON, periodStart).map(stored -> view(studyId, stored));
	}

	private SettlementView view(long studyId, StoredSettlement stored) {
		return views(studyId, List.of(stored)).getFirst();
	}

	private List<SettlementView> views(long studyId, List<StoredSettlement> stored) {
		List<SettlementSnapshot> read = stored.stream().map(row -> this.snapshots.read(row.snapshot())).toList();
		Set<Long> active = this.studyAccess.activeMemberIds(studyId);
		Map<Long, UserProfile> profiles = this.userDirectory
			.profilesOf(read.stream().flatMap(snapshot -> snapshot.members().stream()).map(Member::userId).distinct().toList())
			.stream()
			.collect(Collectors.toMap(UserProfile::userId, Function.identity()));
		return Stream.iterate(0, i -> i < stored.size(), i -> i + 1).map(i -> {
			StoredSettlement row = stored.get(i);
			SettlementSnapshot snapshot = read.get(i);
			return new SettlementView(row.period(), row.periodStart(), row.periodEnd(), row.createdAt(),
					snapshot.previousPeriodStart(), snapshot.seasonSeq(),
					snapshot.members().stream().map(member -> amountOf(member, profiles, active)).toList());
		}).toList();
	}

	private static MemberAmount amountOf(Member member, Map<Long, UserProfile> profiles, Set<Long> active) {
		UserProfile profile = profiles.get(member.userId());
		if (profile == null) {
			throw new IllegalStateException("정산에 있는 사용자가 없어요: " + member.userId());
		}
		return new MemberAmount(member.userId(), profile.login(), active.contains(member.userId()), profile.deleted(),
				member.amountOwed(), member.amountRefundable(), changeOf(member.change()));
	}

	private static @Nullable AmountChange changeOf(@Nullable Change change) {
		return change == null ? null
				: new AmountChange(change.owed(), change.refundable(), change.charged(), change.reversed(), change.paid(),
						change.deposited(), change.refunded());
	}

}
