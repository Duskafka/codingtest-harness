package com.duskafka.studybot.auth.ops;

import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 처음 로그인한 시각 (S24 전환 깔때기). 사용자 행은 처음 로그인할 때 생긴다. 탈퇴한 사람은 다음 단계의 기록이 지워져(9.8) 뺀다. */
@Component
@RequiredArgsConstructor
class LoginFunnel implements FunnelSource {

	private final JdbcClient jdbc;

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.LOGGED_IN, FunnelSource.instantByUser(this.jdbc, """
				select id as user_id, created_at as at from studybot.users where created_at < :before and deleted_at is null
				""", before));
	}

}
