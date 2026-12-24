package com.duskafka.studybot.notification.card;

import com.duskafka.studybot.ledger.SeasonSettlements.MemberAmount;
import com.duskafka.studybot.ledger.SeasonSettlements.SeasonSettlement;
import com.duskafka.studybot.ledger.WeeklySettlements.MemberBalance;
import com.duskafka.studybot.ledger.WeeklySettlements.WeeklySettlement;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummary;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayStatus;
import com.duskafka.studybot.progress.StudyDayBoards.BoardMember;
import com.duskafka.studybot.progress.StudyDayBoards.StudyDayBoard;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * 공유 카드·디스코드 게시의 문구 (5.9 '카드 예시', S14 만들 것 3·5·6, S21 만들 것 3·4, S27 만들 것 4). 순수 계산이다.
 *
 * <ul>
 * <li>현황: 제목 {@code [스터디 이름] 11/20 인증 현황}, 요약 {@code 완료 5명 · 남음 2명 (민수, 지은) · 마감 24:00}. 면제가 있으면
 * {@code · 면제 N명}을 마감 앞에 더한다. 쉬는 날·판정하지 않는 날은 그 안내만 쓴다. 지금 탈퇴한 멤버(그날 다시 가입하지 않음)는 수와 이름에서
 * 뺀다. 공유 유도 웹 푸시의 'N명'(S13)과 맞추고, 탈퇴한 사람 이름이 '남음'으로 공유되지 않게 하려는 것이다 (사람이 정함 2026-11-28).</li>
 * <li>결과: 판정 대상 모두를 센다. 그날 탈퇴한 멤버도 그날까지 판정한다 (R14).</li>
 * <li>결과 문구: 제목 {@code [스터디 이름] 11/20 결과}, 요약 {@code 성공 5명 · 실패 2명 (민수, 지은) · 면제 1명}. 0명인 항목은 쓰지 않는다.</li>
 * <li>이름은 GitHub 로그인명이고 가입 순서로 앞 {@value #MAX_NAMES}명까지, 넘으면 {@code 외 N명}이다 (카카오톡 공유 카드는 짧아야 한다).</li>
 * <li>벌금 금액은 기본으로 빼고, 방장이 '공유 카드 벌금 금액 표시'를 켠 날만 1회 벌금을 넣는다: 현황 {@code 남음 2명 (민수, 지은) · 벌금 1,000원},
 * 결과 {@code 실패 2명 (민수, 지은) · 벌금 1,000원씩} (5.9, 사람이 정함 2026-12-22 S21 세션 "1회 벌금 금액"). 남은 멤버나 실패한 멤버가 없으면 넣지
 * 않는다.</li>
 * <li>주간 정산: 제목 {@code [스터디 이름] 11/16~11/22 주간 정산}, 요약은 끄면 {@code 낼 돈 있음 2명 (민수, 지은)}, 켜면
 * {@code 낼 돈 3,000원 (민수 2,000원, 지은 1,000원)}이다 (사람이 정함 2026-12-22 S21 세션 "꺼도 이름은 표시"). 돌려받을 돈·모자란 보증금·더 낸 돈도
 * 같은 모양으로 이어 쓴다. 지금 탈퇴한 멤버는 현황처럼 뺀다.</li>
 * <li>기수 요약: 제목 {@code [스터디 이름] 1기 요약}, 요약 {@code 완주율 67% (3명 중 2명) · 총 풀이 98개 · 가장 긴 스트릭 21일 · 낼 돈 있음 2명}. 이름을
 * 쓰지 않는다 (사람이 정함 2026-12-23 PR #136 "각자 자기 것 + 최고값은 숫자만"). 정산은 주간 정산처럼 지금 멤버만 세고, 금액은 켰을 때만 합계로 쓴다.</li>
 * <li>돈을 말하는 카드에는 {@link #MONEY_NOTICE}를 함께 준다 (D6, 5.11).</li>
 * <li>마감은 스터디 시간대의 24시간+ 표기다: 다음 날 00:00은 {@code 24:00}, 다음 날 02:00은 {@code 26:00} (S14 PR 판단 기록).</li>
 * </ul>
 */
public final class Cards {

	/** 요약에 쓰는 이름 수. */
	public static final int MAX_NAMES = 10;

	/** 돈을 말하는 카드에 함께 쓰는 안내 (D6, 5.11). */
	public static final String MONEY_NOTICE = "서비스는 돈을 받거나 보내지 않아요";

	private static final String SEPARATOR = " · ";

	private Cards() {
	}

	/**
	 * 그날 현황 카드.
	 *
	 * @param fineAmount 넣을 1회 벌금(원). 넣지 않으면 빈 값이다
	 */
	public static StatusCard status(String studyName, StudyDayBoard board, OptionalInt fineAmount, ZoneId zoneId,
			String url) {
		String title = "[" + studyName + "] " + dateText(board.studyDay()) + " 인증 현황";
		List<BoardMember> done = active(board.withStatus(MemberDayStatus.DONE));
		List<BoardMember> remaining = active(board.withStatus(MemberDayStatus.REMAINING));
		List<BoardMember> exempt = active(board.withStatus(MemberDayStatus.EXEMPT));
		String notice = null;
		String summary;
		if (!board.inSeason()) {
			summary = "오늘은 판정하지 않는 날이에요";
		}
		else if (board.restDay()) {
			summary = "오늘은 쉬는 날이에요";
		}
		else {
			StringBuilder text = new StringBuilder("완료 ").append(done.size()).append("명").append(SEPARATOR).append("남음 ")
				.append(remaining.size()).append("명");
			if (!remaining.isEmpty()) {
				text.append(" (").append(names(remaining)).append(")");
				if (fineAmount.isPresent()) {
					text.append(SEPARATOR).append("벌금 ").append(won(fineAmount.getAsInt()));
					notice = MONEY_NOTICE;
				}
			}
			if (!exempt.isEmpty()) {
				text.append(SEPARATOR).append("면제 ").append(exempt.size()).append("명");
			}
			text.append(SEPARATOR).append("마감 ").append(deadlineText(board.studyDay(), board.endsAt(), zoneId));
			summary = text.toString();
		}
		return new StatusCard(title, summary, notice, url, done.size(), remaining.size(), exempt.size());
	}

	/**
	 * 그날 판정 결과 카드 (이름 포함, 디스코드).
	 *
	 * @param fineAmount 넣을 1회 벌금(원). 넣지 않으면 빈 값이다
	 */
	public static ResultCard result(String studyName, StudyDayBoard board, OptionalInt fineAmount, String url) {
		ResultCounts counts = resultCounts(board.resultCounts());
		String title = "[" + studyName + "] " + dateText(board.studyDay()) + " 결과";
		String notice = null;
		List<String> parts = new ArrayList<>();
		if (counts.success() > 0) {
			parts.add("성공 " + counts.success() + "명");
		}
		if (counts.fail() > 0) {
			parts.add("실패 " + counts.fail() + "명 (" + names(board.withResult(JudgmentResult.FAIL)) + ")");
			if (fineAmount.isPresent()) {
				parts.add("벌금 " + won(fineAmount.getAsInt()) + "씩");
				notice = MONEY_NOTICE;
			}
		}
		if (counts.exempt() > 0) {
			parts.add("면제 " + counts.exempt() + "명");
		}
		return new ResultCard(title, parts.isEmpty() ? "판정한 멤버가 없어요" : String.join(SEPARATOR, parts), notice, url);
	}

	/**
	 * 주간 정산 카드 (S21 만들 것 3). 음수도 숨기지 않고 '더 낸 돈'·'모자란 보증금'으로 따로 쓴다.
	 *
	 * @param showAmounts 금액을 넣는지 ('공유 카드 벌금 금액 표시')
	 */
	public static WeeklyCard weekly(String studyName, WeeklySettlement settlement, boolean showAmounts, String url) {
		String title = "[" + studyName + "] " + periodText(settlement.periodStart(), settlement.periodEnd()) + " 주간 정산";
		List<MemberBalance> members = settlement.members().stream().filter(MemberBalance::active).toList();
		String summary = Stream
			.of(balanceText("낼 돈", members, member -> positive(member.amountOwed()), showAmounts),
					balanceText("돌려받을 돈", members, member -> positive(member.amountRefundable()), showAmounts),
					balanceText("모자란 보증금", members, member -> negative(member.amountRefundable()), showAmounts),
					balanceText("더 낸 돈", members, member -> negative(member.amountOwed()), showAmounts))
			.flatMap(Optional::stream)
			.collect(Collectors.joining(SEPARATOR));
		return new WeeklyCard(title, summary.isEmpty() ? "남은 돈이 없어요" : summary, MONEY_NOTICE, url);
	}

	/** 방장에게 공유를 권하는 주간 정산 웹 푸시 본문 (이름·금액 없음, 5.8 'payload는 개인정보 최소로'). */
	public static String weeklyPushBody(LocalDate periodStart, LocalDate periodEnd) {
		return periodText(periodStart, periodEnd) + " 주간 정산이 나왔어요. 단톡방에 공유해 주세요";
	}

	/**
	 * 기수 요약 카드 (S27 만들 것 4, 디스코드). 사람 이름이 없다.
	 *
	 * @param settlement 기수 정산. 남긴 것이 없으면(벌금 방식 '없음' 등) {@code null}이고, 돈 이야기를 하지 않는다
	 * @param showAmounts 금액을 넣는지 ('공유 카드 벌금 금액 표시')
	 */
	public static SeasonCard season(String studyName, SeasonSummary summary, @Nullable SeasonSettlement settlement,
			boolean showAmounts, String url) {
		String title = "[" + studyName + "] " + summary.seq() + "기 요약";
		String figures = "완주율 " + summary.completionPercent() + "% (" + summary.starters() + "명 중 " + summary.completers()
				+ "명)" + SEPARATOR + "총 풀이 " + summary.totalSolves() + "개" + SEPARATOR + "가장 긴 스트릭 "
				+ summary.longestStreak() + "일";
		if (settlement == null) {
			return new SeasonCard(title, figures, null, url);
		}
		return new SeasonCard(title, figures + SEPARATOR + totalsText(settlement, showAmounts), MONEY_NOTICE, url);
	}

	/** 기수 요약 웹 푸시 본문 (이름·금액 없음, 5.8 'payload는 개인정보 최소로'). 가장 긴 스트릭은 받는 사람의 것이다. */
	public static String seasonPushBody(SeasonSummary summary, long userId) {
		return seasonChannelBody(summary) + ", 내 가장 긴 스트릭 " + summary.longestStreaks().getOrDefault(userId, 0) + "일";
	}

	/** 기수 요약 디스코드 행의 payload 본문. 채널에 올리는 글은 보낼 때 {@link #season}으로 만든다. */
	public static String seasonChannelBody(SeasonSummary summary) {
		return summary.seq() + "기 요약이 나왔어요. 완주율 " + summary.completionPercent() + "%, 총 풀이 " + summary.totalSolves()
				+ "개";
	}

	/** 기수 정산의 합 (이름 없음). 끄면 {@code 낼 돈 있음 2명}, 켜면 {@code 낼 돈 3,000원 (2명)}이다. */
	private static String totalsText(SeasonSettlement settlement, boolean showAmounts) {
		List<MemberAmount> members = settlement.members().stream().filter(MemberAmount::active).toList();
		String totals = Stream
			.of(totalText("낼 돈", members, member -> positive(member.amountOwed()), showAmounts),
					totalText("돌려받을 돈", members, member -> positive(member.amountRefundable()), showAmounts),
					totalText("모자란 보증금", members, member -> negative(member.amountRefundable()), showAmounts),
					totalText("더 낸 돈", members, member -> negative(member.amountOwed()), showAmounts))
			.flatMap(Optional::stream)
			.collect(Collectors.joining(SEPARATOR));
		return totals.isEmpty() ? "남은 돈이 없어요" : totals;
	}

	private static Optional<String> totalText(String label, List<MemberAmount> members,
			ToLongFunction<MemberAmount> amount, boolean showAmounts) {
		LongSummaryStatistics found = members.stream().mapToLong(amount).filter(value -> value > 0).summaryStatistics();
		if (found.getCount() == 0) {
			return Optional.empty();
		}
		return Optional.of(showAmounts ? label + " " + won(found.getSum()) + " (" + found.getCount() + "명)"
				: label + " 있음 " + found.getCount() + "명");
	}

	/** 0원이 아닌 사람들. 끄면 {@code 낼 돈 있음 2명 (민수, 지은)}, 켜면 {@code 낼 돈 3,000원 (민수 2,000원, 지은 1,000원)}. */
	private static Optional<String> balanceText(String label, List<MemberBalance> members,
			ToLongFunction<MemberBalance> amount, boolean showAmounts) {
		List<MemberBalance> found = members.stream().filter(member -> amount.applyAsLong(member) > 0).toList();
		if (found.isEmpty()) {
			return Optional.empty();
		}
		if (!showAmounts) {
			return Optional
				.of(label + " 있음 " + found.size() + "명 (" + cut(found.stream().map(MemberBalance::login).toList()) + ")");
		}
		long total = found.stream().mapToLong(amount).sum();
		return Optional.of(label + " " + won(total) + " ("
				+ cut(found.stream().map(member -> member.login() + " " + won(amount.applyAsLong(member))).toList()) + ")");
	}

	private static long positive(@Nullable Long amount) {
		return amount == null ? 0 : Math.max(amount, 0);
	}

	private static long negative(@Nullable Long amount) {
		return amount == null ? 0 : Math.max(-amount, 0);
	}

	/** 금액 {@code 1,000원}. 서버의 기본 언어와 상관없이 쉼표로 나눈다. */
	static String won(long amount) {
		return String.format(Locale.ROOT, "%,d원", amount);
	}

	/** 결과 알림 웹 푸시 본문 (이름 없음, 5.8 'payload는 개인정보 최소로'). 예: {@code 11/20 결과: 성공 1명 · 실패 2명}. */
	public static String resultPushBody(LocalDate studyDay, ResultCounts counts) {
		List<String> parts = new ArrayList<>();
		if (counts.success() > 0) {
			parts.add("성공 " + counts.success() + "명");
		}
		if (counts.fail() > 0) {
			parts.add("실패 " + counts.fail() + "명");
		}
		if (counts.exempt() > 0) {
			parts.add("면제 " + counts.exempt() + "명");
		}
		return dateText(studyDay) + " 결과: " + String.join(SEPARATOR, parts);
	}

	/**
	 * 그날 판정 결과 수. 면제는 면제권(EXEMPT_TICKET)만 센다. 쉬는 날은 모든 멤버가 EXEMPT_REST라(판정 규칙의 첫 갈래) 세지 않는다. 그래서
	 * 쉬는 날은 셋이 모두 0이다.
	 */
	public static ResultCounts resultCounts(Map<JudgmentResult, Integer> byResult) {
		return new ResultCounts(byResult.getOrDefault(JudgmentResult.SUCCESS, 0),
				byResult.getOrDefault(JudgmentResult.FAIL, 0), byResult.getOrDefault(JudgmentResult.EXEMPT_TICKET, 0));
	}

	/** 지금 탈퇴하지 않은 멤버만. 그날 탈퇴했다 다시 가입한 멤버는 들어간다. */
	private static List<BoardMember> active(List<BoardMember> members) {
		return members.stream().filter(BoardMember::active).toList();
	}

	/** 날짜 {@code 11/20}. */
	public static String dateText(LocalDate day) {
		return day.getMonthValue() + "/" + day.getDayOfMonth();
	}

	/** 기간 {@code 11/16~11/22}. */
	public static String periodText(LocalDate start, LocalDate end) {
		return dateText(start) + "~" + dateText(end);
	}

	static String names(List<BoardMember> members) {
		return cut(members.stream().map(BoardMember::login).toList());
	}

	/** 앞 {@value #MAX_NAMES}개까지 잇고 넘으면 {@code 외 N명}을 붙인다. */
	private static String cut(List<String> names) {
		String text = names.stream().limit(MAX_NAMES).collect(Collectors.joining(", "));
		return names.size() > MAX_NAMES ? text + " 외 " + (names.size() - MAX_NAMES) + "명" : text;
	}

	/** '텍스트 복사'용 줄들 (5.9 '공유가 안 되는 환경'): 제목, 요약, 안내(있을 때), 링크. */
	private static String copyText(String title, String summary, @Nullable String notice, String link) {
		return Stream.of(title, summary, notice, link).filter(Objects::nonNull).collect(Collectors.joining("\n"));
	}

	/** 마감 시각의 24시간+ 표기. 스터디 일 다음 날의 시각은 24를 더한다. */
	static String deadlineText(LocalDate studyDay, Instant endsAt, ZoneId zoneId) {
		LocalDateTime local = endsAt.atZone(zoneId).toLocalDateTime();
		long days = ChronoUnit.DAYS.between(studyDay, local.toLocalDate());
		long hours = days * 24 + local.getHour();
		return String.format("%02d:%02d", hours, local.getMinute());
	}

	/**
	 * 현황 카드.
	 *
	 * @param title 제목
	 * @param summary 요약 한 줄
	 * @param notice 벌금 금액을 넣었을 때의 안내 ({@link #MONEY_NOTICE}). 넣지 않았으면 {@code null}
	 * @param url 오늘 현황 화면 (절대 주소)
	 * @param done 완료 수
	 * @param remaining 남음 수
	 * @param exempt 면제 수
	 */
	public record StatusCard(String title, String summary, @Nullable String notice, String url, int done, int remaining,
			int exempt) {

		public StatusCard {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(summary, "summary");
			Objects.requireNonNull(url, "url");
		}

		public String text() {
			return copyText(this.title, this.summary, this.notice, "현황 보기: " + this.url);
		}

	}

	/**
	 * 결과 카드.
	 *
	 * @param title 제목
	 * @param summary 요약 한 줄 (실패한 멤버 이름 포함)
	 * @param notice 벌금 금액을 넣었을 때의 안내 ({@link #MONEY_NOTICE}). 넣지 않았으면 {@code null}
	 * @param url 그날 상세 화면 (절대 주소)
	 */
	public record ResultCard(String title, String summary, @Nullable String notice, String url) {

		public ResultCard {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(summary, "summary");
			Objects.requireNonNull(url, "url");
		}

	}

	/**
	 * 주간 정산 카드.
	 *
	 * @param title 제목
	 * @param summary 요약 한 줄 (이름 포함, 금액은 켰을 때만)
	 * @param notice 돈을 받거나 보내지 않는다는 안내
	 * @param url 정산 화면 (절대 주소)
	 */
	public record WeeklyCard(String title, String summary, String notice, String url) {

		public WeeklyCard {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(summary, "summary");
			Objects.requireNonNull(notice, "notice");
			Objects.requireNonNull(url, "url");
		}

		public String text() {
			return copyText(this.title, this.summary, this.notice, "정산 보기: " + this.url);
		}

	}

	/**
	 * 기수 요약 카드.
	 *
	 * @param title 제목
	 * @param summary 요약 한 줄 (이름 없음, 금액은 켰을 때 합계만)
	 * @param notice 돈을 받거나 보내지 않는다는 안내. 정산이 없는 기수면 {@code null}
	 * @param url 화면 14의 그 기수 (절대 주소)
	 */
	public record SeasonCard(String title, String summary, @Nullable String notice, String url) {

		public SeasonCard {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(summary, "summary");
			Objects.requireNonNull(url, "url");
		}

	}

	/**
	 * 판정 결과 수.
	 *
	 * @param success 성공
	 * @param fail 실패
	 * @param exempt 면제권
	 */
	public record ResultCounts(int success, int fail, int exempt) {

		/** 결과(성공·실패·면제권)가 하나라도 있는지. 쉬는 날·판정 대상이 없는 날은 없어서 결과 알림을 만들지 않는다 (S14 PR 판단 기록). */
		public boolean hasDecisions() {
			return this.success > 0 || this.fail > 0 || this.exempt > 0;
		}

	}

}
