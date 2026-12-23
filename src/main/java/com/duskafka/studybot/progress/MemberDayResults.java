package com.duskafka.studybot.progress;

import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 기간 안의 멤버 일과 그날 성공했는지 (S24 알림 전환율, metrics.md 10.1). notification이 부른다 (notification → progress, 4.2). */
@Component
@RequiredArgsConstructor
public class MemberDayResults {

	private final JdbcClient jdbc;

	/** 스터디 일이 {@code from}부터 {@code to}까지(양 끝 포함)인 멤버 일. 값은 결과가 성공인지다. 판정하지 않았으면 거짓이다. */
	public Map<Day, Boolean> between(LocalDate from, LocalDate to) {
		return this.jdbc.sql("""
				select study_id, user_id, study_day, coalesce(result = 'SUCCESS', false) as success
				from studybot.member_days where study_day between :from and :to
				""")
			.param("from", from)
			.param("to", to)
			.query((rs, rowNum) -> Map.entry(
					new Day(rs.getLong("study_id"), rs.getLong("user_id"), rs.getObject("study_day", LocalDate.class)),
					rs.getBoolean("success")))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	/** 멤버 일 하나. */
	public record Day(long studyId, long userId, LocalDate studyDay) {
	}

}
