package com.duskafka.studybot.auth;

import java.util.Optional;

/**
 * 계정 삭제에서 한 모듈의 데이터를 지우는 쪽 (결정 제안서 011, 알려진 충돌 3번). auth는 다른 모듈에 의존하지 않으므로, 각 모듈이 이
 * 인터페이스를 구현하고 auth가 단계 순서대로 부른다 (모듈 → auth는 결정 001 ③으로 허용).
 *
 * <p>{@link #erase}는 계정 삭제 트랜잭션 안에서 불린다. 그때 사용자 행은 이미 {@code FOR UPDATE}로 잠겨 있다. 예외를 던지면 트랜잭션 전체가
 * 되돌아간다(거절도 예외로 한다).
 */
public interface AccountDeletionParticipant {

	AccountDeletionPhase phase();

	/**
	 * 이 사용자의 개인정보를 지운다.
	 *
	 * @return 커밋 뒤 트랜잭션 밖에서 할 일(외부 API 등). 없으면 빈 값
	 */
	Optional<AccountDeletionFollowUp> erase(AccountToDelete account);

}
