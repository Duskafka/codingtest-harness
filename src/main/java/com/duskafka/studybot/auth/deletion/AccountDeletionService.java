package com.duskafka.studybot.auth.deletion;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionFollowUpResult;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.auth.persistence.UserRepository;
import com.duskafka.studybot.auth.session.UserSessions;
import com.duskafka.studybot.common.error.UnauthorizedException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 계정 삭제 (5.16, S15 만들 것 1·2, 결정 제안서 011). 한 트랜잭션에서 사용자 행을 잠그고, 모듈마다 참여자를 단계 순서대로 부르고, 세션을
 * 지우고, 사용자를 익명화한다. 커밋 뒤 트랜잭션 밖에서 참여자가 돌려준 일(GitHub App 설치 삭제)을 하고 그 결과를 돌려준다.
 *
 * <ul>
 * <li>사용자 행은 {@code FOR UPDATE}로 잠근다. push 처리가 풀이를 기록하기 전에 같은 행을 {@code FOR KEY SHARE}로 확인하므로, 삭제와 겹친
 * push는 삭제가 끝난 뒤 무시되거나 먼저 커밋돼 함께 지워진다.</li>
 * <li>세션은 같은 트랜잭션에서 지운다. 삭제와 세션 무효화가 함께 커밋돼야 탈퇴한 사용자의 세션이 남지 않는다 (결정 제안서 002 '탈퇴는 즉시
 * 무효화').</li>
 * <li>익명화는 한 문장이다: GitHub ID와 프로필 사진을 지우고 이름을 '탈퇴한 사용자'로, 삭제 시각을 채운다 (data-model 4.3 {@code users}
 * CHECK). 사용자 행은 지우지 않는다. 판정과 원장이 그 행을 가리킨 채 익명으로 남는다 (5.16).</li>
 * </ul>
 */
@Slf4j
@Service
public class AccountDeletionService {

	/** 탈퇴한 사용자의 이름 (5.16 "이름은 '탈퇴한 사용자'"). */
	public static final String ANONYMOUS_LOGIN = "탈퇴한 사용자";

	private final List<AccountDeletionParticipant> participants;

	private final UserRepository userRepository;

	private final UserSessions userSessions;

	private final TransactionTemplate transaction;

	private final Clock clock;

	AccountDeletionService(List<AccountDeletionParticipant> participants, UserRepository userRepository,
			UserSessions userSessions, PlatformTransactionManager transactionManager, Clock clock) {
		this.participants = AccountDeletionParticipants.ordered(participants);
		this.userRepository = userRepository;
		this.userSessions = userSessions;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/**
	 * 이 사용자의 계정을 지운다.
	 *
	 * @return 커밋 뒤 한 일의 결과 (참여자 순서)
	 * @throws UnauthorizedException 이미 삭제한 사용자 (남은 인증 주체로 다시 부름)
	 */
	public List<AccountDeletionFollowUpResult> delete(long userId) {
		Deleted deleted = Objects.requireNonNull(this.transaction.execute(status -> {
			long githubId = this.userRepository.lockActiveForDeletion(userId)
				.orElseThrow(() -> new UnauthorizedException("로그인이 필요해요."));
			AccountToDelete account = new AccountToDelete(userId, githubId);
			List<AccountDeletionFollowUp> pending = new ArrayList<>();
			for (AccountDeletionParticipant participant : this.participants) {
				participant.erase(account).ifPresent(pending::add);
			}
			this.userSessions.deleteAll(userId);
			Instant now = this.clock.instant();
			if (this.userRepository.anonymize(userId, ANONYMOUS_LOGIN, now) != 1) {
				throw new IllegalStateException("잠근 사용자를 익명화하지 못했어요: " + userId);
			}
			return new Deleted(this.userRepository.findCreatedAt(userId), pending);
		}));
		// 백업을 복원할 때 이 줄에서 삭제한 계정의 목록을 뽑는다 (docs/ops/runbooks/restore.md 2-b). 번호는 복원하면 다시 쓰일 수 있어 가입 시각으로 같은 사람인지 가린다
		log.info("계정을 삭제했어요: user={}, createdAt={}", userId, deleted.createdAt());
		List<AccountDeletionFollowUpResult> results = new ArrayList<>(deleted.followUps().size());
		for (AccountDeletionFollowUp followUp : deleted.followUps()) {
			results.add(followUp.run());
		}
		return List.copyOf(results);
	}

	/**
	 * 커밋한 삭제 하나.
	 *
	 * @param createdAt 가입 시각
	 * @param followUps 커밋 뒤 할 일
	 */
	private record Deleted(Instant createdAt, List<AccountDeletionFollowUp> followUps) {
	}

}
