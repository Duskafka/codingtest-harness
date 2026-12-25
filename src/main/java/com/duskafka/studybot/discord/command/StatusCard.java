package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.common.time.DayClock;
import com.duskafka.studybot.notification.DiscordMarkdown;
import com.duskafka.studybot.notification.MoneyNotice;
import com.duskafka.studybot.progress.ExemptReason;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayStatus;
import com.duskafka.studybot.progress.MyStudies.MyStudy;
import com.duskafka.studybot.progress.MyStudies.StudyToday;
import com.duskafka.studybot.progress.MyStudies.TodayMember;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * {@code /현황}의 카드 (S30 만들 것 4). 값과 문구는 오늘 현황 화면(화면 6, {@code StudyDayPage.tsx}·{@code myDay.ts})을 따른다. 최근 풀이는 넣지
 * 않고, 제목을 누르면 화면이 열린다.
 */
final class StatusCard {

	/** 디스코드가 임베드 본문에 받는 가장 긴 길이. */
	private static final int MAX_DESCRIPTION = 4096;

	private static final String SEPARATOR = " · ";

	private StatusCard() {
	}

	static CommandReply.Card of(MyStudy study, StudyToday today, String url) {
		String title = "[" + DiscordMarkdown.escape(study.name()) + "] " + dateText(today.studyDay()) + " 인증 현황";
		return new CommandReply.Card(title, url, description(study, today));
	}

	private static String description(MyStudy study, StudyToday today) {
		StringBuilder text = new StringBuilder(String.join("\n", summary(study, today))).append("\n");
		String notice = today.members().stream().anyMatch(member -> member.fineTotal() != null)
				? "\n\n" + MoneyNotice.TEXT : "";
		int left = today.members().size();
		for (TodayMember member : today.members()) {
			String line = "\n" + memberLine(member, today);
			String ending = (left > 1 ? leftOut(left - 1) : "") + notice;
			if (text.length() + line.length() + ending.length() > MAX_DESCRIPTION) {
				break;
			}
			text.append(line);
			left--;
		}
		return text.append(left > 0 ? leftOut(left) : "").append(notice).toString();
	}

	private static String leftOut(int count) {
		return "\n외 " + count + "명은 화면에서 볼 수 있어요";
	}

	/** 멤버 줄 앞의 줄들: 마감이나 닫힘, 쉬는 날 같은 안내, 상태별 수, 내 남은 면제권. */
	private static List<String> summary(MyStudy study, StudyToday today) {
		List<String> lines = new ArrayList<>();
		LocalDate closingDay = study.closingDay();
		boolean closed = closingDay != null && today.studyDay().isAfter(closingDay);
		if (closed) {
			lines.add("닫힌 스터디예요. " + dateText(closingDay) + "까지의 풀이만 세요.");
		}
		else {
			// <t:초:R>은 디스코드가 보는 사람에게 남은 시간('3시간 후')으로 바꿔 보여 준다
			lines.add("마감 " + DayClock.format(today.endsAt(), today.studyDay(), study.zoneId()) + " (<t:"
					+ today.endsAt().getEpochSecond() + ":R>)");
			if (closingDay != null) {
				lines.add(dateText(closingDay) + "까지 하고 닫히는 스터디예요.");
			}
			if (!today.inSeason()) {
				lines.add("기수 밖의 날이라 아무도 판정하지 않아요.");
			}
			else if (today.restDay()) {
				lines.add("쉬는 날이에요. 이날은 아무도 실패로 판정하지 않아요.");
			}
		}
		lines.add("완료 " + today.count(MemberDayStatus.DONE) + "명" + SEPARATOR + "남음 "
				+ today.count(MemberDayStatus.REMAINING) + "명" + SEPARATOR + "면제 " + today.count(MemberDayStatus.EXEMPT)
				+ "명");
		if (!closed) {
			today.members()
				.stream()
				.filter(member -> member.me() && canUseExemption(member, today))
				.forEach(me -> lines.add(exemptionLine(me, today)));
		}
		return lines;
	}

	/** 화면 6이 면제권 칸을 보이는 때와 같다. 쉬는 날, 판정하지 않는 날(가입한 날, 기수 밖), 이미 판정한 날에는 면제권을 쓸 일이 없다. */
	private static boolean canUseExemption(TodayMember me, StudyToday today) {
		return !today.restDay() && me.progress().status() != MemberDayStatus.NOT_JUDGED && me.result() == null;
	}

	private static String exemptionLine(TodayMember me, StudyToday today) {
		if (today.exemptionsPerSeason() == 0 && !me.exemptionUsed()) {
			return "이번 기수에는 면제권이 없어요.";
		}
		return "내 남은 면제권 " + me.exemptionsRemaining() + "/" + today.exemptionsPerSeason() + "개";
	}

	private static String memberLine(TodayMember member, StudyToday today) {
		List<String> facts = new ArrayList<>();
		Label label = labelOf(member);
		facts.add(label.text());
		if (label.counted()) {
			facts.add(member.solvedCount() + "/" + today.dailyGoal() + "문제");
		}
		if (member.exemptionUsed() && label != Label.TICKET && label != Label.JUDGED_TICKET) {
			facts.add(Label.TICKET.text());
		}
		if (member.failCount() != null && member.fineTotal() != null) {
			facts.add("실패 " + member.failCount() + "번");
			facts.add((today.depositRefund() ? "보증금에서 " : "") + String.format(Locale.ROOT, "%,d원", member.fineTotal()));
		}
		if (member.selfReportRatio() != null) {
			facts.add("수동 인증 " + Math.round(member.selfReportRatio() * 100) + "%");
		}
		return "**" + DiscordMarkdown.escape(member.login()) + "**" + badge(member) + " " + String.join(SEPARATOR, facts);
	}

	private static String badge(TodayMember member) {
		if (member.me()) {
			return member.owner() ? " (나, 방장)" : " (나)";
		}
		return member.owner() ? " (방장)" : "";
	}

	/** 화면의 {@code dayStatusLabel}과 같다: 판정 결과가 있으면 그것이 먼저다. */
	private static Label labelOf(TodayMember member) {
		JudgmentResult result = member.result();
		if (result != null) {
			return switch (result) {
				case SUCCESS -> Label.SUCCESS;
				case FAIL -> Label.FAIL;
				case EXEMPT_REST -> Label.REST_DAY;
				case EXEMPT_TICKET -> Label.JUDGED_TICKET;
			};
		}
		return switch (member.progress().status()) {
			case DONE -> Label.DONE;
			case REMAINING -> Label.REMAINING;
			case EXEMPT -> exemptLabel(member.progress().exemptReason());
			case NOT_JUDGED -> Label.NOT_JUDGED;
		};
	}

	private static Label exemptLabel(@Nullable ExemptReason reason) {
		return reason == ExemptReason.REST_DAY ? Label.REST_DAY : Label.TICKET;
	}

	private static String dateText(LocalDate day) {
		return day.getMonthValue() + "/" + day.getDayOfMonth();
	}

	/**
	 * 상태 이름.
	 *
	 * <p>{@code counted}는 푼 수를 함께 보일지다. 쉬는 날과 판정하지 않는 날은 푼 수가 판정에 쓰이지 않는다. 판정 전의 면제권 사용은 보인다. 목표를 채우면
	 * 성공이 되고 면제권을 돌려받는다 (R8).
	 */
	private enum Label {

		SUCCESS("성공", true),

		FAIL("실패", true),

		DONE("완료", true),

		REMAINING("남음", true),

		REST_DAY("쉬는 날", false),

		TICKET("면제권 사용", true),

		JUDGED_TICKET("면제권 사용", false),

		NOT_JUDGED("판정하지 않는 날", false);

		private final String text;

		private final boolean counted;

		Label(String text, boolean counted) {
			this.text = text;
			this.counted = counted;
		}

		String text() {
			return this.text;
		}

		boolean counted() {
			return this.counted;
		}

	}

}
