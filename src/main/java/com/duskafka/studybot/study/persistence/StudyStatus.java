package com.duskafka.studybot.study.persistence;

/**
 * 스터디 상태 ({@code studies.status}, glossary {@code StudyStatus}).
 *
 * <ul>
 * <li>{@link #ACTIVE}: 판정 배치·마감 전 알림이 다루는 스터디 ({@code StudyRepository#findActiveIds}).</li>
 * <li>{@link #CLOSED}: 계정 삭제로 마지막 활성 멤버가 나간 스터디 (5.16, R14, 사람이 정함 2026-11-29). 판정 배치(남은 날 포함)·마감 전
 * 알림·초대 수락에서 빠진다. 방장이 직접 닫는 기능은 백로그다.</li>
 * </ul>
 */
public enum StudyStatus {

	ACTIVE,

	CLOSED

}
