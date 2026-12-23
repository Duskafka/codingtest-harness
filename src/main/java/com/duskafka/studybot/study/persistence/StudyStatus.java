package com.duskafka.studybot.study.persistence;

/**
 * 스터디 상태 ({@code studies.status}, glossary {@code StudyStatus}).
 *
 * <ul>
 * <li>{@link #ACTIVE}: 판정 배치·마감 전 알림이 다루는 스터디 ({@code StudyRepository#findActiveIds}). 방장이 닫기를 예약한 스터디도 닫히는 날을
 * 판정할 때까지는 여기다.</li>
 * <li>{@link #CLOSED}: 닫힌 스터디. 판정·마감 전 알림·초대 수락에서 빠진다. 닫힌 길은 둘이고 {@code studies.closing_day}로 가른다.
 * <ul>
 * <li>방장의 예약 ({@code closing_day} 있음, R14, S23): 닫히는 날까지 판정했다. 판정 배치가 기수 정산을 확정할 때까지는 이어서 다룬다.</li>
 * <li>계정 삭제로 마지막 활성 멤버가 나감 ({@code closing_day} 없음, 5.16, 사람이 정함 2026-11-29): 남은 날도 판정하지 않는다.</li>
 * </ul>
 * </li>
 * </ul>
 */
public enum StudyStatus {

	ACTIVE,

	CLOSED

}
