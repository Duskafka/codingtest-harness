package com.duskafka.studybot.auth;

import com.duskafka.studybot.auth.persistence.UserRepository;
import com.duskafka.studybot.common.error.UnauthorizedException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
	 * 여러 사용자를 {@link #holdActive}처럼 한 번에 잡는다. 사용자 ID 순서로 잠근다 (S22). 이의는 신청자·대상 멤버·결정자의 행을 모두
	 * 가리키므로, 다른 행을 잠그기 전에 이것으로 먼저 잡아야 그중 한 사람의 계정 삭제와 서로 기다리지 않는다 (결정 제안서 017 '잠금 순서').
	 *
	 * @return 탈퇴하지 않은 사용자의 ID
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Set<Long> holdAllActive(Collection<Long> userIds) {
		return userIds.isEmpty() ? Set.of() : Set.copyOf(this.userRepository.holdAllActive(userIds));
	}

	/**
	 * {@link #holdActive}와 같지만 기다리지 않는다. 지금 계정 삭제가 진행 중이면 바로 거짓이다 (S22). 계정 삭제가 다른 사용자에게 알림을 남길 때
	 * 쓴다. 그 사람도 동시에 계정을 삭제하고 있으면 서로 기다리게 되기 때문이다. 스터디 행을 이미 잡은 쓰기가 그사이 들어온 멤버에게 알림을 남길 때도 같은 까닭으로 쓴다
	 * (규칙 변경, S15 후속). 받는 사람을 미리 알면 이것 말고 {@link #holdAllActive}로 스터디 행보다 먼저 잡는다. 거짓이었던 계정 삭제가 거절돼 되돌아가면 그
	 * 사람은 알림을 받지 못하기 때문이다. 다음 실행에 맡길 수 있는 쓰기는 거짓이면 이번에 하지 않는다 (기수 정산 확정, S27).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean tryHoldActive(long userId) {
		return this.userRepository.tryHoldActive(userId).isPresent();
	}

	/**
	 * {@link #holdActive}와 같지만, 탈퇴했으면 401로 거절한다 (S15 후속, PR #39 열린 질문 6). 요청한 사용자 자신의 개인정보·멤버십을 새로
	 * 남기는 쓰기(수동 인증, 레포 연결 등)가 맨 앞에서 부른다. 계정 삭제와 겹치면 삭제가 끝날 때까지 기다렸다가 401로 끝나서, 삭제 뒤에 그
	 * 사용자의 행이 남지 않는다. 개수 한도가 있는 쓰기(초대 수락, 푸시 구독 등록, 스터디 만들기)는 {@link #requireActiveInTurn}을 부른다.
	 *
	 * @throws UnauthorizedException 탈퇴한 사용자
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireActive(long userId) {
		if (!holdActive(userId)) {
			throw loginRequired();
		}
	}

	/**
	 * {@link #requireActive}와 같고, 같은 사용자의 이런 쓰기를 한 줄로 세운다. 사용자마다 개수 한도가 있는 것(하는 스터디, 알림을 받는 기기)을 세고
	 * 넣을 때 쓴다. 겹친 요청이 서로의 새 행을 보지 못하고 함께 한도를 넘는 일을 막는다. 사용자 행을 {@code FOR NO KEY UPDATE}로 잠가서, 같은 행을
	 * {@code FOR KEY SHARE}로 잡는 다른 쓰기(push로 풀이 기록 등)는 기다리게 하지 않는다. 같은 사람의 로그인 갱신은 기다린다.
	 * {@link #requireActive}처럼 스터디 행보다 먼저 부른다
	 * (결정 제안서 011 '잠금').
	 *
	 * @throws UnauthorizedException 탈퇴한 사용자
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireActiveInTurn(long userId) {
		if (this.userRepository.lockActive(userId).isEmpty()) {
			throw loginRequired();
		}
	}

	private static UnauthorizedException loginRequired() {
		return new UnauthorizedException("로그인이 필요해요.");
	}

}
