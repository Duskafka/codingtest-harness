package com.duskafka.studybot.study.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 규칙 변경과 방장 위임의 기록 ({@code study_rule_changes}, {@code study_owner_changes}, S05 후속). 바꾸는 쓰기와 같은 트랜잭션에서 넣기만 한다.
 * 읽는 화면이나 API는 없고, 하루 한도를 볼 때 규칙을 바꾼 횟수만 센다 ({@link #countRuleChangesSince}). 바꾼 사람의 사용자 행은 부르는 쪽이 스터디 행보다 먼저 잡아 둔다 (결정 제안서 011 '잠금').
 */
@Component
@RequiredArgsConstructor
public class StudyChangeHistory {

	private final JdbcClient jdbc;

	/**
	 * 지금 저장돼 있는 마지막 규칙 버전의 값을 이 사람이 바꾼 것으로 남긴다. 방장이 저장한 규칙 전체는 언제나 마지막 버전에 있다(예정된 변경이 없으면 지금
	 * 규칙). 버전을 지우고 다시 만든 뒤에 부른다.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void rulesChanged(long studyId, long changedBy, Instant changedAt) {
		int inserted = this.jdbc.sql("""
				insert into studybot.study_rule_changes (study_id, changed_by, changed_at, rules)
				select r.study_id, :changedBy, :changedAt,
					to_jsonb(r) - array['id', 'study_id', 'effective_from', 'created_at']
				from studybot.study_rules r
				where r.study_id = :studyId
				order by r.effective_from desc
				limit 1
				""")
			.param("studyId", studyId)
			.param("changedBy", changedBy)
			.param("changedAt", OffsetDateTime.ofInstant(changedAt, ZoneOffset.UTC))
			.update();
		if (inserted != 1) {
			throw new IllegalStateException("규칙 버전이 없어 변경을 남기지 못했어요: study=" + studyId);
		}
	}

	/**
	 * 이 스터디에서 {@code since}부터 규칙을 바꾼 횟수. 첫 줄은 스터디를 만들 때의 것으로 보고 세지 않는다 (V25보다 먼저 만든
	 * 스터디는 첫 변경이 첫 줄이다). 스터디 행을 잠근 뒤에 불러야 겹친 변경도 센다.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public int countRuleChangesSince(long studyId, Instant since) {
		return this.jdbc.sql("""
				select count(*) from studybot.study_rule_changes c
				where c.study_id = :studyId and c.changed_at >= :since
					and c.id > (select min(f.id) from studybot.study_rule_changes f where f.study_id = :studyId)
				""")
			.param("studyId", studyId)
			.param("since", OffsetDateTime.ofInstant(since, ZoneOffset.UTC))
			.query(Integer.class)
			.single();
	}

	/** 방장을 넘긴 것을 남긴다. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void ownerChanged(long studyId, long fromUserId, long toUserId, Instant changedAt) {
		this.jdbc.sql("""
				insert into studybot.study_owner_changes (study_id, from_user_id, to_user_id, changed_at)
				values (:studyId, :fromUserId, :toUserId, :changedAt)
				""")
			.param("studyId", studyId)
			.param("fromUserId", fromUserId)
			.param("toUserId", toUserId)
			.param("changedAt", OffsetDateTime.ofInstant(changedAt, ZoneOffset.UTC))
			.update();
	}

}
