package com.duskafka.studybot.progress.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 멤버 일 행을 만들고 잠그고 센 수를 고친다 (5.5 '만들 것', S09 만들 것 2·4). 현황을 위해 하루치를 읽는다 (S10).
 *
 * <p>쓰기와 잠금은 엔티티를 거치지 않고 네이티브 쿼리만 쓴다. open-in-view로 요청 내내 열려 있는 EntityManager에 앞서 읽은 엔티티가 남아 있으면,
 * 잠금 쿼리가 행을 잠그더라도 그 엔티티를 DB 값으로 다시 채우지 않고 그대로 돌려준다 (S07 PR #14 리뷰,
 * {@code GithubInstallationRepository#lockCurrentState}). 모두 쓰기 트랜잭션 안에서 부른다.
 */
public interface MemberDayRepository extends JpaRepository<MemberDay, Long> {

	/**
	 * 멤버 일 행이 없으면 만든다 (센 수 0, 미판정). 이미 있으면 아무것도 하지 않는다. 동시에 둘이 만들어도 UNIQUE 위반 없이 한 행만 남는다
	 * (나중 트랜잭션은 앞 트랜잭션이 끝날 때까지 기다린다). 다음에 {@link #lock}으로 잠근다.
	 *
	 * @param seasonId 그날을 담은 기수 행. 기수 밖인 날이면 {@code null}
	 * @return 넣은 행 수
	 */
	@Modifying
	@Query(value = """
			insert into studybot.member_days (study_id, user_id, study_day, season_id, solved_count, version)
			values (:studyId, :userId, :studyDay, cast(:seasonId as bigint), 0, 0)
			on conflict (study_id, user_id, study_day) do nothing
			""", nativeQuery = true)
	int insertIfAbsent(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("studyDay") LocalDate studyDay, @Param("seasonId") @Nullable Long seasonId);

	/**
	 * 멤버 일 행을 잠그고 지금 값을 읽는다 ({@code SELECT ... FOR UPDATE}, 5.5). 트랜잭션이 끝날 때까지 같은 행을 잠그는 배정·판정은
	 * 기다린다. 그래서 '미판정·면제권 없음·목표 미달'을 확인하고 배정하는 사이에 다른 배정이나 판정이 끼어들지 못한다.
	 */
	@Query(value = """
			select id as "id", solved_count as "solvedCount", (exemption_used_at is not null) as "exemptionUsed",
				(result is not null) as "judged", coalesce(result = 'FAIL', false) as "failed"
			from studybot.member_days
			where study_id = :studyId and user_id = :userId and study_day = :studyDay
			for update
			""", nativeQuery = true)
	Optional<LockedMemberDay> lock(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("studyDay") LocalDate studyDay);

	/**
	 * 풀이를 배정하려고 멤버 일 행을 잠그고 지금 값을 읽는다. {@link #lock}과 같고, 그 행이 풀이를 받은 시각보다 뒤에 판정됐는지도 읽는다
	 * ({@code judged_at > received_at}). 받은 시각보다 늦게 처리한 풀이(워커 지연·재시도·관리자 재처리)를 가린다 (R4 '늦게 처리된 풀이',
	 * S18).
	 */
	@Query(value = """
			select id as "id", solved_count as "solvedCount", (exemption_used_at is not null) as "exemptionUsed",
				(result is not null) as "judged", coalesce(result = 'FAIL', false) as "failed",
				coalesce(judged_at > :receivedAt, false) as "judgedAfterReceipt"
			from studybot.member_days
			where study_id = :studyId and user_id = :userId and study_day = :studyDay
			for update
			""", nativeQuery = true)
	Optional<LockedAssignmentDay> lockForAssignment(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("studyDay") LocalDate studyDay, @Param("receivedAt") Instant receivedAt);

	/**
	 * 잠근 멤버 일 행의 판정 결과와 그 판정에 쓰는 값 (늦게 처리한 풀이의 자동 정정, S18). 같은 트랜잭션에서 이미 잠근 행을 다시 잠그므로
	 * 기다리지 않는다.
	 */
	@Query(value = """
			select result as "result", solved_count as "solvedCount", (exemption_used_at is not null) as "exemptionUsed"
			from studybot.member_days
			where id = :id
			for update
			""", nativeQuery = true)
	Optional<JudgedMemberDay> lockJudged(@Param("id") long id);

	/** 한 사람의 그날 멤버 일 (이의 신청, S22). 잠그지 않는다. */
	@Query(value = """
			select id as "id", study_id as "studyId", user_id as "userId", season_id as "seasonId", rule_id as "ruleId",
				result as "result", judged_at as "judgedAt", solved_count as "solvedCount",
				(exemption_used_at is not null) as "exemptionUsed", version as "version"
			from studybot.member_days
			where study_id = :studyId and user_id = :userId and study_day = :studyDay
			""", nativeQuery = true)
	Optional<AppealedMemberDay> findForAppeal(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("studyDay") LocalDate studyDay);

	/** 멤버 일의 지금 {@code version} (이의 결정이 잠그기 전에 읽는다, 5.12 '동시 결정'). 잠그지 않는다. */
	@Query(value = "select version from studybot.member_days where id = :id", nativeQuery = true)
	Optional<Integer> findVersion(@Param("id") long id);

	/** 이의로 고칠 멤버 일을 잠그고 지금 값을 읽는다 (S22). */
	@Query(value = """
			select id as "id", study_id as "studyId", user_id as "userId", season_id as "seasonId", rule_id as "ruleId",
				result as "result", judged_at as "judgedAt", solved_count as "solvedCount",
				(exemption_used_at is not null) as "exemptionUsed", version as "version"
			from studybot.member_days
			where id = :id
			for update
			""", nativeQuery = true)
	Optional<AppealedMemberDay> lockForAppeal(@Param("id") long id);

	/**
	 * 판정 결과를 고친다 (늦게 처리한 풀이의 자동 정정, R4·R9, S18. 이의, R10, S22). 판정 시각({@code judged_at})·규칙 버전은 그대로 두고 결과를 정한 곳과
	 * 낙관적 잠금 값을 바꾼다 (사람이 정함, 2026-12-18 S18 세션 "LATE_SOLVE, judged_at 그대로"). 결과가 {@code fromResult}일 때만
	 * 고친다. 행을 잠근 뒤에 부른다.
	 *
	 * @return 고친 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.member_days
			set result = :toResult, result_source = :resultSource, version = version + 1
			where id = :id and result = :fromResult
			""", nativeQuery = true)
	int correctResult(@Param("id") long id, @Param("fromResult") String fromResult, @Param("toResult") String toResult,
			@Param("resultSource") String resultSource);

	/**
	 * 한 곳이 실패로 정한 멤버 일을 ID 순서로 읽는다 (P1 기간 원장 백필, S20). 판정에 쓴 규칙과 기수가 남은 행만이다 (판정이 늘 채운다). 잠그지
	 * 않는다.
	 */
	@Query(value = """
			select id as "id", study_id as "studyId", user_id as "userId", season_id as "seasonId", rule_id as "ruleId"
			from studybot.member_days
			where result = 'FAIL' and result_source = :resultSource and season_id is not null and rule_id is not null
				and id > :afterId
			order by id
			limit :limit
			""", nativeQuery = true)
	List<FailedDay> findFailures(@Param("resultSource") String resultSource, @Param("afterId") long afterId,
			@Param("limit") int limit);

	/** 멤버 일 행을 잠그고 아직 그곳이 정한 실패인지 본다 (S20 백필). 행이 없으면 빈 값이다. */
	@Query(value = """
			select coalesce(result = 'FAIL' and result_source = :resultSource, false)
			from studybot.member_days
			where id = :id
			for update
			""", nativeQuery = true)
	Optional<Boolean> lockFailure(@Param("id") long id, @Param("resultSource") String resultSource);

	/** 멤버 일들의 스터디 일 (원장 줄이 가리키는 날, S20). */
	@Query("select m.id as id, m.studyDay as studyDay from MemberDay m where m.id in :ids")
	List<MemberDayDate> findStudyDays(@Param("ids") Collection<Long> ids);

	/**
	 * 센 수를 그 날의 {@code study_day_solves} 행 수로 다시 센다 (S09 만들 것 4). 낙관적 잠금 값도 올린다. 행을 잠근 뒤에 부른다.
	 *
	 * @return 고친 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.member_days m
			set solved_count = (select count(*) from studybot.study_day_solves s
					where s.study_id = m.study_id and s.user_id = m.user_id and s.study_day = m.study_day),
				version = m.version + 1
			where m.id = :id
			""", nativeQuery = true)
	int recountSolved(@Param("id") long id);

	/**
	 * 스터디 하루의 멤버 일 행들 (S10 현황). 조회 전용 DTO로 읽어 엔티티를 영속성 컨텍스트에 올리지 않는다. 인덱스
	 * {@code member_days_study_day_ix}를 쓴다. 잠그지 않는다.
	 */
	@Query("""
			select new com.duskafka.studybot.progress.persistence.MemberDayRow(m.userId, m.solvedCount, m.exemptionUsedAt,
				m.result, m.judgedAt)
			from MemberDay m
			where m.studyId = :studyId and m.studyDay = :studyDay
			""")
	List<MemberDayRow> findDayRows(@Param("studyId") long studyId, @Param("studyDay") LocalDate studyDay);

	/**
	 * 한 사용자의 여러 스터디 멤버 일 (내 스터디 목록의 오늘 상태, S16. 통계의 달력, S26). 스터디마다 오늘이 달라(시간대·기준 시각) 날짜 구간으로 읽고 부르는
	 * 쪽이 (스터디, 스터디 일)로 고른다. 조회 전용 DTO로 읽고 잠그지 않는다.
	 */
	@Query("""
			select new com.duskafka.studybot.progress.persistence.MyMemberDayRow(m.studyId, m.studyDay, m.solvedCount,
				m.exemptionUsedAt, m.result)
			from MemberDay m
			where m.userId = :userId and m.studyId in :studyIds and m.studyDay between :from and :to
			""")
	List<MyMemberDayRow> findMyDayRows(@Param("userId") long userId, @Param("studyIds") Collection<Long> studyIds,
			@Param("from") LocalDate from, @Param("to") LocalDate to);

	/**
	 * 한 사용자의 스트릭을 스터디마다 센다 (domain-rules 3.1, S26). 성공과 실패로 판정된 날만 읽고, 실패를 만날 때마다 구간을 나눠 구간마다 성공을 센다.
	 * 마지막 구간의 수가 지금 스트릭, 가장 큰 수가 가장 긴 스트릭이다. 면제·판정 전·기수 밖인 날은 읽지 않으니 세지도 끊지도 않는다. 성공이나 실패가 없는
	 * 스터디는 빠진다. 스터디 수와 상관없이 쿼리 한 번이고, UNIQUE {@code (study_id, user_id, study_day)} 인덱스를 쓴다.
	 *
	 * @param studyIds 스터디 ID들
	 * @param fromDays 스터디마다 세기 시작하는 스터디 일. {@code studyIds}와 같은 순서, 같은 길이
	 */
	@Query(value = """
			with decided as (
				select m.study_id, m.result,
					count(*) filter (where m.result = 'FAIL') over (partition by m.study_id order by m.study_day) as run
				from unnest(cast(:studyIds as bigint[]), cast(:fromDays as date[])) as counted (study_id, from_day)
				join studybot.member_days m
					on m.study_id = counted.study_id and m.user_id = :userId and m.study_day >= counted.from_day
				where m.result in ('SUCCESS', 'FAIL')
			), runs as (
				select study_id, run, count(*) filter (where result = 'SUCCESS') as successes
				from decided
				group by study_id, run
			)
			select study_id as "studyId", (array_agg(successes order by run desc))[1] as "current",
				max(successes) as "longest"
			from runs
			group by study_id
			""", nativeQuery = true)
	List<StreakRow> findStreaks(@Param("userId") long userId, @Param("studyIds") Long[] studyIds,
			@Param("fromDays") LocalDate[] fromDays);

	/**
	 * 한 스터디에서 사람마다 가장 긴 스트릭을 기간(기수) 안에서 센다 (기수 요약, S27). 세는 방법은 {@link #findStreaks}와 같고 기간 밖의 날을 읽지 않는
	 * 것만 다르다. 성공이나 실패가 없는 사람은 빠진다.
	 *
	 * @param userIds 사용자 ID들
	 * @param fromDays 사람마다 세기 시작하는 스터디 일. {@code userIds}와 같은 순서, 같은 길이
	 * @param toDay 기간의 마지막 스터디 일
	 */
	@Query(value = """
			with decided as (
				select m.user_id, m.result,
					count(*) filter (where m.result = 'FAIL') over (partition by m.user_id order by m.study_day) as run
				from unnest(cast(:userIds as bigint[]), cast(:fromDays as date[])) as counted (user_id, from_day)
				join studybot.member_days m
					on m.study_id = :studyId and m.user_id = counted.user_id
						and m.study_day between counted.from_day and :toDay
				where m.result in ('SUCCESS', 'FAIL')
			), runs as (
				select user_id, run, count(*) filter (where result = 'SUCCESS') as successes
				from decided
				group by user_id, run
			)
			select user_id as "userId", max(successes) as "count" from runs group by user_id
			""", nativeQuery = true)
	List<UserCount> findLongestStreaks(@Param("studyId") long studyId, @Param("userIds") Long[] userIds,
			@Param("fromDays") LocalDate[] fromDays, @Param("toDay") LocalDate toDay);

	/** 한 스터디에서 기간(기수)의 날에 센 풀이 수의 합 (기수 요약, S27). 판정하지 않은 날(가입한 날)에 센 것도 들어간다. */
	@Query(value = """
			select coalesce(sum(solved_count), 0) from studybot.member_days
			where study_id = :studyId and study_day between :fromDay and :toDay
			""", nativeQuery = true)
	long sumSolved(@Param("studyId") long studyId, @Param("fromDay") LocalDate fromDay, @Param("toDay") LocalDate toDay);

	/**
	 * 면제권을 쓴 시각을 남긴다 (5.7, S11 만들 것 5). 이미 썼으면 바꾸지 않는다. 행을 잠근 뒤에 부른다.
	 *
	 * @return 고친 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.member_days set exemption_used_at = :usedAt, version = version + 1
			where id = :id and exemption_used_at is null
			""", nativeQuery = true)
	int markExemptionUsed(@Param("id") long id, @Param("usedAt") Instant usedAt);

	/**
	 * 면제권을 취소한다 (R8, S11 만들 것 5). 쓰지 않았으면 바꾸지 않는다. 행을 잠근 뒤에 부른다.
	 *
	 * @return 고친 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.member_days set exemption_used_at = null, version = version + 1
			where id = :id and exemption_used_at is not null
			""", nativeQuery = true)
	int clearExemption(@Param("id") long id);

	/**
	 * 한 멤버가 기간(이번 기수) 안에 쓴 면제권 수 (pseudocode '면제권 사용'). 성공으로 판정된 날은 면제권을 돌려받았으니 세지 않는다 (R8).
	 * 판정 전인 날과 면제(면제권)로 판정된 날을 센다. 기간은 기수 행의 날짜다 (5.13 '주의할 것': 경계는 날짜로 본다).
	 */
	@Query(value = """
			select count(*) from studybot.member_days
			where study_id = :studyId and user_id = :userId and study_day between :fromDay and :toDay
				and exemption_used_at is not null and result is distinct from 'SUCCESS'
			""", nativeQuery = true)
	long countUsedExemptions(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("fromDay") LocalDate fromDay, @Param("toDay") LocalDate toDay);

	/** {@link #countUsedExemptions}를 스터디의 멤버마다 한 번에 센다 (현황의 남은 면제권, S11 만들 것 6). 쓴 적 없는 멤버는 빠진다. */
	@Query(value = """
			select user_id as "userId", count(*) as "count" from studybot.member_days
			where study_id = :studyId and study_day between :fromDay and :toDay
				and exemption_used_at is not null and result is distinct from 'SUCCESS'
			group by user_id
			""", nativeQuery = true)
	List<UserCount> countUsedExemptionsByUser(@Param("studyId") long studyId, @Param("fromDay") LocalDate fromDay,
			@Param("toDay") LocalDate toDay);

	/**
	 * 판정 결과를 남긴다 (5.10, S12 만들 것 4). 결과가 이미 있으면 바꾸지 않는다 (다시 돌려도 안전, 5.10 '주의할 것'). 그날의 기수 행이 비어
	 * 있으면 채운다 (다음 기수 행이 생기기 전에 만든 행). 행을 잠근 뒤에 부른다.
	 *
	 * @param result 판정 결과 ({@code JudgmentResult} 이름)
	 * @param resultSource 결과를 정한 곳 (판정 배치는 {@code BATCH})
	 * @param ruleId 판정에 쓴 규칙 버전
	 * @param seasonId 그날을 담은 기수 행
	 * @return 고친 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.member_days
			set result = :result, result_source = :resultSource, judged_at = :judgedAt, rule_id = :ruleId,
				season_id = coalesce(season_id, cast(:seasonId as bigint)), version = version + 1
			where id = :id and result is null
			""", nativeQuery = true)
	int recordJudgment(@Param("id") long id, @Param("result") String result, @Param("resultSource") String resultSource,
			@Param("judgedAt") Instant judgedAt, @Param("ruleId") long ruleId, @Param("seasonId") @Nullable Long seasonId);

	/**
	 * 기간(이번 기수) 안에 실패로 판정된 날 수를 멤버마다 센다 (현황의 P1 정산 표시, S12 만들 것 7). 실패가 없는 멤버는 빠진다. 기간은 기수 행의
	 * 날짜다.
	 */
	@Query(value = """
			select user_id as "userId", count(*) as "count" from studybot.member_days
			where study_id = :studyId and study_day between :fromDay and :toDay and result = 'FAIL'
			group by user_id
			""", nativeQuery = true)
	List<UserCount> countFailuresByUser(@Param("studyId") long studyId, @Param("fromDay") LocalDate fromDay,
			@Param("toDay") LocalDate toDay);

	/** 실패로 판정된 멤버 일 ({@link #findFailures}). */
	interface FailedDay {

		long getId();

		long getStudyId();

		long getUserId();

		long getSeasonId();

		long getRuleId();

	}

	/** 멤버 일의 스터디 일 ({@link #findStudyDays}). */
	interface MemberDayDate {

		long getId();

		LocalDate getStudyDay();

	}

	/** 한 스터디에서 센 스트릭 ({@link #findStreaks}). */
	interface StreakRow {

		long getStudyId();

		long getCurrent();

		long getLongest();

	}

	/** 사용자마다 센 수. */
	interface UserCount {

		long getUserId();

		long getCount();

	}

	/** 잠그고 읽은 멤버 일의 지금 값 중 배정에 필요한 것. */
	interface LockedMemberDay {

		long getId();

		int getSolvedCount();

		boolean getExemptionUsed();

		boolean getJudged();

		/** 실패로 판정됐는지 ({@code result = 'FAIL'}). 확인 대기 지정(S10)이 본다. */
		boolean getFailed();

	}

	/** 배정하려고 잠근 멤버 일의 지금 값 ({@link #lockForAssignment}). */
	interface LockedAssignmentDay extends LockedMemberDay {

		/** 풀이를 받은 시각보다 뒤에 판정됐는지 ({@code judged_at > received_at}). 판정 전이면 거짓이다. */
		boolean getJudgedAfterReceipt();

	}

	/** 이의가 보는 멤버 일 ({@link #findForAppeal}, {@link #lockForAppeal}). 판정 전이면 판정 값이 {@code null}이다. */
	interface AppealedMemberDay {

		long getId();

		long getStudyId();

		long getUserId();

		@Nullable Long getSeasonId();

		@Nullable Long getRuleId();

		/** 판정 결과 ({@code JudgmentResult} 이름). */
		@Nullable String getResult();

		@Nullable Instant getJudgedAt();

		int getSolvedCount();

		boolean getExemptionUsed();

		int getVersion();

	}

	/** 자동 정정하려고 잠근 멤버 일의 판정 결과와 그 판정에 쓰는 값 ({@link #lockJudged}). */
	interface JudgedMemberDay {

		/** 판정 결과 ({@code JudgmentResult} 이름). 판정 전이면 {@code null}. */
		@Nullable String getResult();

		int getSolvedCount();

		boolean getExemptionUsed();

	}

}
