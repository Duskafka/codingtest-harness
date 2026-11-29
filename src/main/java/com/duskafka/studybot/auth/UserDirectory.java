package com.duskafka.studybot.auth;

import com.duskafka.studybot.auth.persistence.UserRepository;
import com.duskafka.studybot.common.error.UnauthorizedException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 다른 모듈이 사용자를 찾을 때 쓰는 공개 API. 엔티티는 내주지 않고 필요한 값만 준다. */
@Service
@RequiredArgsConstructor
public class UserDirectory {

	private final UserRepository userRepository;

	/** 이 GitHub ID로 가입한(탈퇴하지 않은) 사용자의 ID. 탈퇴하면 GitHub ID를 지우므로 찾지 못한다 (5.16). */
	@Transactional(readOnly = true)
	public Optional<Long> findUserIdByGithubId(long githubId) {
		return this.userRepository.findActiveIdByGithubId(githubId);
	}

	/**
	 * 사용자들의 화면용 정보. 쿼리 한 번으로 가져온다 (S10 오늘 현황, architecture.md 6장 ⑤). 없는 ID는 빠진다. 순서는 정하지 않는다.
	 */
	@Transactional(readOnly = true)
	public List<UserProfile> profilesOf(Collection<Long> userIds) {
		if (userIds.isEmpty()) {
			return List.of();
		}
		return this.userRepository.findProfiles(userIds);
	}

	/**
	 * 이 사용자가 탈퇴하지 않았는지 확인하고, 부르는 쪽 트랜잭션이 끝날 때까지 계정 삭제가 그 사이에 끼지 못하게 한다 (S15, 결정 제안서 011
	 * '잠금'). 사용자 행을 {@code FOR KEY SHARE}로 잡는다. 계정 삭제가 진행 중이면 끝날 때까지 기다렸다가 다시 보므로, 삭제가 커밋됐으면
	 * 거짓이다. 이 사용자의 개인정보를 새로 남기기 전(push로 풀이 기록)에 부른다.
	 *
	 * @return 탈퇴하지 않았으면 참
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean holdActive(long userId) {
		return this.userRepository.holdActive(userId).isPresent();
	}

	/**
	 * {@link #holdActive}와 같지만, 탈퇴했으면 401로 거절한다 (S15 후속, PR #39 열린 질문 6). 요청한 사용자 자신의 개인정보·멤버십을 새로
	 * 남기는 쓰기(초대 수락, 수동 인증, 푸시 구독 등록, 레포 연결, 스터디 만들기)가 맨 앞에서 부른다. 계정 삭제와 겹치면 삭제가 끝날 때까지
	 * 기다렸다가 401로 끝나서, 삭제 뒤에 그 사용자의 행이 남지 않는다.
	 *
	 * @throws UnauthorizedException 탈퇴한 사용자
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireActive(long userId) {
		if (!holdActive(userId)) {
			throw new UnauthorizedException("로그인이 필요해요.");
		}
	}

}
