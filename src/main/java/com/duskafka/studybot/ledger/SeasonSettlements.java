package com.duskafka.studybot.ledger;

import com.duskafka.studybot.ledger.settlement.SettlementQueryService;
import com.duskafka.studybot.ledger.settlement.SettlementView;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 기수 요약이 읽는 기수 정산 스냅샷 (S27 만들 것 4, 5.11, 5.13). {@link WeeklySettlements}처럼 notification이 부른다. 권한 검사는 하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SeasonSettlements {

	private final SettlementQueryService settlements;

	/**
	 * 이날 시작한 기수의 정산. 벌금 방식이 '없음'인 기수와, 정산 스냅샷(S21)을 배포하기 전에 확정된 기수는 남긴 것이 없어 빈 값이다 (5.11).
	 */
	public Optional<SeasonSettlement> startingOn(long studyId, LocalDate startDay) {
		return this.settlements.season(studyId, startDay).map(SeasonSettlement::of);
	}

	/**
	 * 기수 정산 하나.
	 *
	 * @param createdAt 확정한 시각
	 * @param members 멤버마다의 금액. 나간 사람도 그 기수에 원장 줄이 있으면 들어 있다
	 */
	public record SeasonSettlement(Instant createdAt, List<MemberAmount> members) {

		public SeasonSettlement {
			Objects.requireNonNull(createdAt, "createdAt");
			members = List.copyOf(members);
		}

		private static SeasonSettlement of(SettlementView view) {
			return new SeasonSettlement(view.createdAt(),
					view.members()
						.stream()
						.map(member -> new MemberAmount(member.userId(), member.login(), member.active(), member.deleted(),
								member.amountOwed(), member.amountRefundable()))
						.toList());
		}

	}

	/**
	 * 한 사람이 그 기수에 남긴 금액.
	 *
	 * @param userId 사용자 ID
	 * @param login 지금의 GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 낼 돈. 음수면 더 낸 것이다. 벌금 방식 기수가 아니면 {@code null}
	 * @param amountRefundable 돌려받을 돈. 음수면 모자란 것이다. 보증금 방식 기수가 아니면 {@code null}
	 */
	public record MemberAmount(long userId, String login, boolean active, boolean deleted, @Nullable Long amountOwed,
			@Nullable Long amountRefundable) {

		public MemberAmount {
			Objects.requireNonNull(login, "login");
		}

	}

}
