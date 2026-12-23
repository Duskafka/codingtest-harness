package com.duskafka.studybot.study;

import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 초대 링크를 연 횟수 ({@code invitation_opens}, V20, product 2.5 '초대 링크 열기'). 링크와 날짜(서울)마다 횟수만 남기고 누가 열었는지는 남기지
 * 않는다 (사람이 정함 2026-12-17 PR #100, 2026-12-23 S24 세션 "링크·날짜별, 로그인 전만"). 지표 화면(notification)이 읽는다
 * (notification → study, 4.2).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InvitationOpens {

	private final JdbcClient jdbc;

	private final Clock clock;

	/** 한 번 열었다. 남기지 못해도 예외를 던지지 않는다. 가입하려는 사람의 미리보기가 지표 때문에 실패하면 안 된다. */
	public void record(long invitationId) {
		try {
			this.jdbc.sql("""
					insert into studybot.invitation_opens as o (invitation_id, day, opens) values (:id, :day, 1)
					on conflict (invitation_id, day) do update set opens = o.opens + 1
					""").param("id", invitationId).param("day", OpsWeek.dayOf(this.clock.instant())).update();
		}
		catch (RuntimeException ex) {
			log.warn("초대 링크를 연 횟수를 남기지 못했어요: invitation={}", invitationId, ex);
		}
	}

	/** 그날(서울)까지 모든 링크를 연 횟수의 합과 처음 연 날. */
	public Total totalUntil(LocalDate day) {
		return this.jdbc.sql("""
				select coalesce(sum(opens), 0) as opens, min(day) as since from studybot.invitation_opens where day <= :day
				""")
			.param("day", day)
			.query((rs, rowNum) -> new Total(rs.getLong("opens"), rs.getObject("since", LocalDate.class)))
			.single();
	}

	/** @param since 처음 센 날. 아직 없으면 {@code null} */
	public record Total(long opens, @Nullable LocalDate since) {
	}

}
