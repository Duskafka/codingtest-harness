package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.Study;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 기수 하나의 이어가기 질문과 그 기간 (R13 '이어가기 확인', 5.13, S27). 기수의 날짜와 규칙만으로 정한다. 질문을 보내는 작업이나 판정 배치가 늦게 돌아도
 * 여닫는 시각은 그대로다 (5.13 '주의할 것').
 *
 * <p>study 모듈 안에서 함께 쓴다 ({@code study.StudyContinuations}도 씀). 하위 패키지라 다른 모듈은 쓰지 못한다 (결정 001 ①, ArchUnit).
 *
 * @param seasonId 기수 행 ID
 * @param seasonSeq 기수 번호
 * @param lastDay 기수의 마지막 스터디 일
 * @param opensAt 질문을 보내고 응답을 받기 시작하는 시각. 끝나기 {@value #DAYS_BEFORE_END}일 전 날의 마감 전 알림 시각이다. 기수가 그보다 짧아 그날이
 * 기수 전이면 기수 첫날이다 (사람이 정함 2026-12-24 S27 세션 "마감 전 알림과 같은 시각")
 * @param closesAt 응답을 닫는 시각. 마지막 날이 끝나는 시각이고, 그만한 멤버가 탈퇴하는 시각이다 (R14)
 */
public record ContinuationQuestion(long seasonId, int seasonSeq, LocalDate lastDay, Instant opensAt, Instant closesAt) {

	/** 기수가 끝나기 며칠 전에 묻는지 (5.13). */
	public static final int DAYS_BEFORE_END = 7;

	public ContinuationQuestion {
		Objects.requireNonNull(lastDay, "lastDay");
		Objects.requireNonNull(opensAt, "opensAt");
		Objects.requireNonNull(closesAt, "closesAt");
	}

	public static ContinuationQuestion of(Season season, RuleVersionCalendar calendar) {
		LocalDate lastDay = season.getEndDay();
		LocalDate weekBefore = lastDay.minusDays(DAYS_BEFORE_END);
		LocalDate askDay = weekBefore.isBefore(season.getStartDay()) ? season.getStartDay() : weekBefore;
		return new ContinuationQuestion(season.getId(), season.getSeq(), lastDay, calendar.reminderAt(askDay),
				calendar.startOf(lastDay.plusDays(1)));
	}

	/**
	 * 이 스터디에 지금 열려 있는 질문. 다음 기수가 없거나({@link Study#hasNextSeason}) 질문 기간이 아니면 빈 값이다. 누구에게 묻는지는 보지 않는다.
	 *
	 * @param seasons 스터디의 기수 행
	 */
	public static Optional<ContinuationQuestion> openAt(Instant now, Study study, List<Season> seasons,
			RuleVersionCalendar calendar) {
		if (!study.hasNextSeason()) {
			return Optional.empty();
		}
		LocalDate today = calendar.studyDayOf(now);
		return seasons.stream()
			.filter(season -> season.contains(today))
			.findFirst()
			.map(season -> of(season, calendar))
			.filter(question -> !question.isBeforeOpening(now) && !question.isClosedAt(now));
	}

	/** 아직 묻기 전인지. */
	public boolean isBeforeOpening(Instant at) {
		return at.isBefore(this.opensAt);
	}

	/** 마지막 날이 끝나 더는 응답을 받지 않는지. */
	public boolean isClosedAt(Instant at) {
		return !at.isBefore(this.closesAt);
	}

}
