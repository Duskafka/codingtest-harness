package com.duskafka.studybot.notification.card;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.SeasonSettlements.MemberAmount;
import com.duskafka.studybot.ledger.SeasonSettlements.SeasonSettlement;
import com.duskafka.studybot.notification.card.Cards.SeasonCard;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummary;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 기수 요약의 문구 (S27 만들 것 4). 이름은 어디에도 쓰지 않는다 (사람이 정함 2026-12-23 PR #136 "각자 자기 것 + 최고값은 숫자만"). 문구는 에이전트
 * 판단이다 (S27 PR 판단 기록).
 */
class SeasonCardTest {

	private static final String URL = "https://studybot.example.invalid/studies/1/season?seq=3";

	private static final String FIGURES = "완주율 67% (3명 중 2명) · 총 풀이 98개 · 가장 긴 스트릭 21일";

	@Test
	@DisplayName("S27: 음수를 숨기지 않는다. 더 낸 돈, 돌려받을 돈, 모자란 보증금을 이름 없이 수와 합계로 쓴다")
	void negativesAndDeposits() {
		MemberAmount[] members = { member("a", 2000L, null), member("b", -500L, null), member("c", null, 6000L),
				member("d", null, 7000L), member("e", null, -1000L) };

		assertThat(card(false, members).summary())
			.isEqualTo(FIGURES + " · 낼 돈 있음 1명 · 돌려받을 돈 있음 2명 · 모자란 보증금 있음 1명 · 더 낸 돈 있음 1명");
		assertThat(card(true, members).summary()).isEqualTo(
				FIGURES + " · 낼 돈 2,000원 (1명) · 돌려받을 돈 13,000원 (2명) · 모자란 보증금 1,000원 (1명) · 더 낸 돈 500원 (1명)");
	}

	@Test
	@DisplayName("S27: 모두 0원이면 '남은 돈이 없어요'다. 지금 멤버가 아닌 사람은 주간 정산 카드처럼 세지 않는다")
	void nothingLeftAmongMembers() {
		MemberAmount former = new MemberAmount(9, "gone", false, false, 9000L, null);

		assertThat(card(true, member("a", 0L, null), former).summary()).isEqualTo(FIGURES + " · 남은 돈이 없어요");
		assertThat(card(true, member("a", 1000L, null), former).summary()).isEqualTo(FIGURES + " · 낼 돈 1,000원 (1명)");
		assertThat(card(false).notice()).isEqualTo("서비스는 돈을 받거나 보내지 않아요");
	}

	@Test
	@DisplayName("S27: 정산이 없는 기수는 돈 이야기를 하지 않는다. 제목은 기수 번호다")
	void withoutSettlement() {
		SeasonCard card = Cards.season("알고리즘반", summary(3, 2), null, true, URL);

		assertThat(card.title()).isEqualTo("[알고리즘반] 3기 요약");
		assertThat(card.summary()).isEqualTo(FIGURES);
		assertThat(card.notice()).isNull();
		assertThat(card.url()).isEqualTo(URL);
	}

	@Test
	@DisplayName("S27: 완주율은 반올림한 %다. 첫날 멤버가 없으면 0%다")
	void completionIsRounded() {
		assertThat(summary(3, 1).completionPercent()).isEqualTo(33);
		assertThat(summary(8, 1).completionPercent()).as("12.5").isEqualTo(13);
		assertThat(summary(7, 7).completionPercent()).isEqualTo(100);
		assertThat(summary(0, 0).completionPercent()).isZero();
	}

	@Test
	@DisplayName("S27: 웹 푸시의 가장 긴 스트릭은 받는 사람의 것이다. 성공한 날이 없으면 0일이다")
	void pushBodyHasOnlyMyStreak() {
		assertThat(Cards.seasonPushBody(summary(3, 2), 1))
			.isEqualTo("3기 요약이 나왔어요. 완주율 67%, 총 풀이 98개, 내 가장 긴 스트릭 21일");
		assertThat(Cards.seasonPushBody(summary(3, 2), 2)).endsWith("내 가장 긴 스트릭 0일");
	}

	private static SeasonSummary summary(int starters, int completers) {
		return new SeasonSummary(1, 3, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 28), starters, completers, 98,
				Map.of(1L, 21, 2L, 0), List.of());
	}

	private static MemberAmount member(String login, @Nullable Long owed, @Nullable Long refundable) {
		return new MemberAmount(1, login, true, false, owed, refundable);
	}

	private static SeasonCard card(boolean showAmounts, MemberAmount... members) {
		return Cards.season("알고리즘반", summary(3, 2),
				new SeasonSettlement(Instant.parse("2026-12-01T15:40:00Z"), List.of(members)), showAmounts, URL);
	}

}
