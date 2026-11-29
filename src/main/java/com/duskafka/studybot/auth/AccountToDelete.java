package com.duskafka.studybot.auth;

/**
 * 지우는 계정 (계정 삭제 참여자에게 넘김, 결정 제안서 011). 익명화하기 전 값이다.
 *
 * @param userId {@code users.id}
 * @param githubId 삭제 전 GitHub 사용자 ID. 아직 사용자에게 잇지 못한 가입 전 설치(계정 ID = GitHub ID)를 찾을 때 쓴다 (security.md 9.8
 * '가입 전 설치 포함 … 탈퇴 시 삭제')
 */
public record AccountToDelete(long userId, long githubId) {
}
