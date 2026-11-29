package com.duskafka.studybot.auth;

/**
 * 계정 삭제가 커밋된 뒤 트랜잭션 밖에서 하는 일 (결정 제안서 011 '커밋 뒤 할 일'). 결과는 {@code DELETE /api/me} 응답에 담긴다. 실패해도
 * 예외를 던지지 않고 결과로 알린다. 삭제는 이미 커밋됐기 때문이다.
 */
@FunctionalInterface
public interface AccountDeletionFollowUp {

	AccountDeletionFollowUpResult run();

}
