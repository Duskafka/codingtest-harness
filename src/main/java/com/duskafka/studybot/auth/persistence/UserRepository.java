package com.duskafka.studybot.auth.persistence;

import com.duskafka.studybot.auth.UserProfile;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

	/**
	 * GitHub ID로 사용자를 만들거나, 이미 있으면 GitHub 로그인 이름과 아바타만 갱신하고 사용자 ID를 돌려준다.
	 * 가입 시각({@code created_at})은 처음 만들 때만 정한다.
	 *
	 * <p>PostgreSQL {@code INSERT ... ON CONFLICT}를 한 문장으로 써서, 같은 사람이 동시에 처음 로그인해도
	 * {@code github_id} UNIQUE 위반 없이 행 하나로 끝난다. 쓰기 트랜잭션 안에서 불러야 한다.
	 */
	@Query(value = """
			insert into studybot.users (github_id, github_login, avatar_url, created_at)
			values (:githubId, :githubLogin, :avatarUrl, :createdAt)
			on conflict (github_id) do update
				set github_login = excluded.github_login,
					avatar_url = excluded.avatar_url
			returning id
			""", nativeQuery = true)
	long upsertByGithubId(@Param("githubId") long githubId, @Param("githubLogin") String githubLogin,
			@Param("avatarUrl") @Nullable String avatarUrl, @Param("createdAt") Instant createdAt);

	/** 사용자들의 화면용 정보 (조회 전용 DTO 쿼리, OD-04 기본안). 엔티티를 영속성 컨텍스트에 올리지 않는다. */
	@Query("""
			select new com.duskafka.studybot.auth.UserProfile(u.id, u.githubLogin, u.avatarUrl,
				case when u.deletedAt is null then false else true end)
			from User u where u.id in :ids
			""")
	List<UserProfile> findProfiles(@Param("ids") Collection<Long> ids);

	/** GitHub ID로 탈퇴하지 않은 사용자의 ID를 찾는다. */
	@Query("select u.id from User u where u.githubId = :githubId and u.deletedAt is null")
	Optional<Long> findActiveIdByGithubId(@Param("githubId") long githubId);

	/**
	 * 탈퇴하지 않은 사용자 행을 {@code FOR UPDATE}로 잠근다 (계정 삭제, 결정 제안서 011). Hibernate의 쓰기 잠금({@code FOR NO KEY UPDATE})과 달리
	 * {@code FOR KEY SHARE}와 부딪혀서, 풀이를 기록하려는 push 처리({@link #holdActive})가 삭제가 끝날 때까지 기다린다.
	 *
	 * @return 잠갔으면 그 사용자의 GitHub ID(익명화 전 값), 없거나 이미 탈퇴했으면 빈 값
	 */
	@Query(value = "select github_id from studybot.users where id = :id and deleted_at is null for update",
			nativeQuery = true)
	Optional<Long> lockActiveForDeletion(@Param("id") long id);

	/**
	 * 탈퇴하지 않은 사용자 행을 {@code FOR KEY SHARE}로 확인한다. 계정 삭제가 그 행을 잠그고 있으면 끝날 때까지 기다렸다가 다시 본다. 그래서
	 * 삭제가 커밋된 뒤에는 빈 값이다. 로그인 갱신({@code FOR NO KEY UPDATE})과는 서로 기다리지 않는다.
	 */
	@Query(value = "select id from studybot.users where id = :id and deleted_at is null for key share",
			nativeQuery = true)
	Optional<Long> holdActive(@Param("id") long id);

	/**
	 * 탈퇴하지 않은 사용자 행을 {@code FOR NO KEY UPDATE}로 잠근다. {@link #holdActive}처럼 계정 삭제를 기다리고, 이 잠금끼리도 한 줄로 선다.
	 * {@code FOR KEY SHARE}({@link #holdActive}, 이 사용자를 가리키는 행의 외래 키 확인)와는 서로 기다리지 않는다. 로그인 갱신({@link #upsertByGithubId})과는 서로 기다린다.
	 */
	@Query(value = "select id from studybot.users where id = :id and deleted_at is null for no key update",
			nativeQuery = true)
	Optional<Long> lockActive(@Param("id") long id);

	/** 여러 사용자를 {@link #holdActive}처럼 ID 순서로 잡는다 (S22). */
	@Query(value = """
			select id from studybot.users where id in (:ids) and deleted_at is null order by id for key share
			""", nativeQuery = true)
	List<Long> holdAllActive(@Param("ids") Collection<Long> ids);

	/** {@link #holdActive}와 같지만 계정 삭제가 그 행을 잠그고 있으면 기다리지 않고 빈 값이다 (S22). */
	@Query(value = """
			select id from studybot.users where id = :id and deleted_at is null for key share skip locked
			""", nativeQuery = true)
	Optional<Long> tryHoldActive(@Param("id") long id);

	/** 가입 시각. 계정을 삭제해도 남는다. */
	@Query("select u.createdAt from User u where u.id = :id")
	Instant findCreatedAt(@Param("id") long id);

	/**
	 * 사용자를 익명화한다 (5.16): GitHub ID와 프로필 사진을 지우고, 이름을 익명 값으로, 삭제 시각을 채운다. {@code github_id}가 비면
	 * {@code deleted_at}이 있어야 해서(CHECK) 한 문장으로 한다. 이미 탈퇴했으면 바꾸지 않는다.
	 *
	 * @return 바뀐 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.users
			set github_id = null, github_login = :anonymousLogin, avatar_url = null, deleted_at = :deletedAt
			where id = :id and deleted_at is null
			""", nativeQuery = true)
	int anonymize(@Param("id") long id, @Param("anonymousLogin") String anonymousLogin,
			@Param("deletedAt") Instant deletedAt);

	/**
	 * 탈퇴하지 않은 사용자인지 (요청마다 탈퇴 확인, S15 후속). 잠그지 않고 기본키로 한 번 읽는다. 없는 사용자도 거짓이다.
	 */
	@Query("select count(u) > 0 from User u where u.id = :id and u.deletedAt is null")
	boolean existsActiveById(@Param("id") long id);

}
