package com.duskafka.studybot.ledger;

import com.duskafka.studybot.ledger.settlement.SettlementQueryService;
import com.duskafka.studybot.ledger.settlement.SettlementView;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 주간 정산 카드가 읽는 스냅샷 (S21 만들 것 3·6). notification이 부른다 (notification → ledger, architecture.md 4.2, 사람이 정함 2026-12-17
 * PR #100). 권한 검사는 하지 않는다. 부르는 쪽이 먼저 한다.
 */
@Component
@RequiredArgsConstructor
public class WeeklySettlements {

	private final SettlementQueryService settlements;

	/** 가장 최근 주간 정산. 아직 없으면 빈 값이다. */
	public Optional<WeeklySettlement> latest(long studyId) {
		return this.settlements.latestWeek(studyId).map(WeeklySettlement::of);
	}

	/** 그 주(월요일)의 정산. */
	public Optional<WeeklySettlement> startingOn(long studyId, LocalDate monday) {
		return this.settlements.week(studyId, monday).map(WeeklySettlement::of);
	}

	/**
	 * 주간 정산 하나.
	 *
	 * @param periodStart 그 주의 월요일
	 * @param periodEnd 그 주의 일요일
	 * @param members 멤버마다의 금액. 나간 사람도 원장 줄이 있으면 들어 있다
	 */
	public record WeeklySettlement(LocalDate periodStart, LocalDate periodEnd, List<MemberBalance> members) {

		public WeeklySettlement {
			Objects.requireNonNull(periodStart, "periodStart");
			Objects.requireNonNull(periodEnd, "periodEnd");
			members = List.copyOf(members);
		}

		private static WeeklySettlement of(SettlementView view) {
			return new WeeklySettlement(view.periodStart(), view.periodEnd(),
					view.members()
						.stream()
						.map(member -> new MemberBalance(member.login(), member.active(), member.amountOwed(),
								member.amountRefundable()))
						.toList());
		}

	}

	/**
	 * 한 사람의 만든 시점 잔액.
	 *
	 * @param login 지금의 GitHub 로그인 이름
	 * @param active 지금 멤버인지
	 * @param amountOwed 낼 돈. 음수면 더 낸 것이다. 벌금 방식 기수가 없었으면 {@code null}
	 * @param amountRefundable 돌려받을 돈. 음수면 모자란 것이다. 보증금 방식 기수가 없었으면 {@code null}
	 */
	public record MemberBalance(String login, boolean active, @Nullable Long amountOwed,
			@Nullable Long amountRefundable) {

		public MemberBalance {
			Objects.requireNonNull(login, "login");
		}

	}

}
