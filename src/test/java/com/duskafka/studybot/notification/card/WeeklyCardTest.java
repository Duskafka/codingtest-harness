package com.duskafka.studybot.notification.card;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.WeeklySettlements.MemberBalance;
import com.duskafka.studybot.ledger.WeeklySettlements.WeeklySettlement;
import com.duskafka.studybot.notification.card.Cards.WeeklyCard;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 주간 정산 카드의 문구 (S21 만들 것 3·5·6, 사람이 정함 2026-12-22 S21 세션 "꺼도 이름은 표시"). 음수와 보증금 쪽 문구는 에이전트 판단이다 (S21 PR 판단
 * 기록 '꼭 봐 주세요').
 */
class WeeklyCardTest {

	private static final String URL = "https://studybot.example.invalid/studies/1/settlement";

	private static final String NOTICE = "서비스는 돈을 받거나 보내지 않아요";

	@Test
	@DisplayName("S21: 금액 표시를 끄면(기본) 낼 돈이 남은 사람 수와 이름만 쓴다. 금액과 숫자는 없다")
	void namesOnlyByDefault() {
		WeeklyCard card = card(false, member("minsu", 2000L, null), member("jieun", 1000L, null),
				member("haneul", 0L, null));

		assertThat(card.title()).isEqualTo("[알고리즘반] 11/16~11/22 주간 정산");
		assertThat(card.summary()).isEqualTo("낼 돈 있음 2명 (minsu, jieun)");
		assertThat(card.text()).isEqualTo("""
				[알고리즘반] 11/16~11/22 주간 정산
				낼 돈 있음 2명 (minsu, jieun)
				%s
				정산 보기: %s""".formatted(NOTICE, URL)).doesNotContain("원)", "2,000", "3,000");
	}

	@Test
	@DisplayName("S21: 금액 표시를 켜면 합계와 이름 옆 금액을 쓴다")
	void amountsWhenOn() {
		WeeklyCard card = card(true, member("minsu", 2000L, null), member("jieun", 1000L, null),
				member("haneul", 0L, null));

		assertThat(card.summary()).isEqualTo("낼 돈 3,000원 (minsu 2,000원, jieun 1,000원)");
		assertThat(card.text()).endsWith("\n" + NOTICE + "\n정산 보기: " + URL);
	}

	@Test
	@DisplayName("S21: 음수를 숨기지 않는다. 더 낸 돈, 돌려받을 돈, 모자란 보증금을 따로 쓴다")
	void negativesAndDeposits() {
		MemberBalance[] members = { member("a", 2000L, 6000L), member("b", -500L, 7000L), member("c", 0L, -1000L) };

		assertThat(card(false, members).summary())
			.isEqualTo("낼 돈 있음 1명 (a) · 돌려받을 돈 있음 2명 (a, b) · 모자란 보증금 있음 1명 (c) · 더 낸 돈 있음 1명 (b)");
		assertThat(card(true, members).summary()).isEqualTo(
				"낼 돈 2,000원 (a 2,000원) · 돌려받을 돈 13,000원 (a 6,000원, b 7,000원) · 모자란 보증금 1,000원 (c 1,000원) · 더 낸 돈 500원 (b 500원)");
	}

	@Test
	@DisplayName("S21: 모두 0원이거나 원장 줄이 없으면 '남은 돈이 없어요'다")
	void nothingLeft() {
		assertThat(card(false, member("a", 0L, null), member("b", null, 0L)).summary()).isEqualTo("남은 돈이 없어요");
		assertThat(card(true).summary()).isEqualTo("남은 돈이 없어요");
	}

	@Test
	@DisplayName("S21: 지금 멤버가 아닌 사람은 이름도 금액도 카드에 넣지 않는다 (현황 카드와 같음)")
	void formerMembersAreExcluded() {
		MemberBalance former = new MemberBalance("gone", false, 9000L, null);

		assertThat(card(false, former, member("a", 1000L, null)).summary()).isEqualTo("낼 돈 있음 1명 (a)");
		assertThat(card(true, former, member("a", 1000L, null)).summary()).isEqualTo("낼 돈 1,000원 (a 1,000원)");
	}

	@Test
	@DisplayName("S21: 이름은 앞 10명까지이고 넘으면 '외 N명'이다. 합계는 모두를 더한다")
	void manyNamesAreCut() {
		MemberBalance[] members = IntStream.rangeClosed(1, 12)
			.mapToObj(i -> member("m" + i, 1000L, null))
			.toArray(MemberBalance[]::new);

		assertThat(card(false, members).summary())
			.isEqualTo("낼 돈 있음 12명 (m1, m2, m3, m4, m5, m6, m7, m8, m9, m10 외 2명)");
		assertThat(card(true, members).summary()).startsWith("낼 돈 12,000원 (m1 1,000원, ").endsWith("m10 1,000원 외 2명)");
	}

	private static MemberBalance member(String login, @Nullable Long owed, @Nullable Long refundable) {
		return new MemberBalance(login, true, owed, refundable);
	}

	private static WeeklyCard card(boolean showAmounts, MemberBalance... members) {
		return Cards.weekly("알고리즘반",
				new WeeklySettlement(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 22), List.of(members)),
				showAmounts, URL);
	}

}
