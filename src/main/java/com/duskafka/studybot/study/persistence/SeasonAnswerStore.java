package com.duskafka.studybot.study.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이어가기 응답 저장소 (data-model.md 4.3에 더할 {@code season_answers}, V21, S27, 결정 제안서 020). 기수와 멤버십마다 마지막 응답 하나만 있다.
 * JPA 트랜잭션 관리자가 같은 JDBC 연결을 내주므로 멤버십을 바꾸는 것과 같은 트랜잭션이다.
 */
@Component
@RequiredArgsConstructor
public class SeasonAnswerStore {

	private final JdbcClient jdbc;

	/** 응답을 남긴다. 이미 답했으면 마지막 값으로 바꾼다. 스터디 행을 잠근 뒤에 부른다 (결정 제안서 006). */
	@Transactional(propagation = Propagation.MANDATORY)
	public void save(long seasonId, long membershipId, ContinuationAnswer answer, Instant answeredAt) {
		this.jdbc.sql("""
				insert into studybot.season_answers (season_id, membership_id, answer, answered_at)
				values (:seasonId, :membershipId, :answer, :answeredAt)
				on conflict (season_id, membership_id)
				do update set answer = excluded.answer, answered_at = excluded.answered_at
				""")
			.param("seasonId", seasonId)
			.param("membershipId", membershipId)
			.param("answer", answer.name())
			.param("answeredAt", OffsetDateTime.ofInstant(answeredAt, ZoneOffset.UTC))
			.update();
	}

	/** 그 멤버십의 이 기수 응답. 답하지 않았으면 빈 값이다. */
	@Transactional(readOnly = true)
	public Optional<ContinuationAnswer> find(long seasonId, long membershipId) {
		return this.jdbc
			.sql("select answer from studybot.season_answers where season_id = :seasonId and membership_id = :membershipId")
			.param("seasonId", seasonId)
			.param("membershipId", membershipId)
			.query(String.class)
			.optional()
			.map(ContinuationAnswer::valueOf);
	}

	/** 이 기수에 답한 멤버십 ID. 무엇이라고 답했는지는 가리지 않는다. */
	@Transactional(readOnly = true)
	public Set<Long> answeredMembershipIds(long seasonId) {
		return Set.copyOf(this.jdbc.sql("select membership_id from studybot.season_answers where season_id = :seasonId")
			.param("seasonId", seasonId)
			.query(Long.class)
			.list());
	}

	/** 이 기수에 그만한다고 답한 멤버십 ID, ID 순서. 그 뒤 나갔거나 방장이 된 멤버십도 있다. */
	@Transactional(readOnly = true)
	public List<Long> stoppedMembershipIds(long seasonId) {
		return this.jdbc.sql("""
				select membership_id from studybot.season_answers
				where season_id = :seasonId and answer = 'STOP' order by membership_id
				""").param("seasonId", seasonId).query(Long.class).list();
	}

}
