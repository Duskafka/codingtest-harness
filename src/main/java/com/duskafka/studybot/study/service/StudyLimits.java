package com.duskafka.studybot.study.service;

import java.time.Duration;

/** S05의 고정값. 스펙에 정해진 값과, 정해지지 않아 S05 PR 판단 기록에 남긴 값. */
public final class StudyLimits {

	/** 정원 (5.1 'MVP는 30명'). 방장 포함. */
	public static final int CAPACITY = 30;

	/** 초대 만료 (5.1 '기본 7일'). S05에서는 바꿀 수 없다 (S05 PR 판단 기록). */
	public static final Duration INVITATION_TTL = Duration.ofDays(7);

	/** 초대 하나의 사용 횟수 최댓값과 기본값. 정원보다 클 이유가 없어 정원과 같다 (S05 PR 판단 기록). */
	public static final int MAX_INVITATION_USES = CAPACITY;

	/** 한 사람이 하는(닫히지 않았고 지금 멤버인) 스터디 수. 만든 것과 가입한 것을 함께 센다 (사람이 정함, 2026-12-26). */
	public static final int STUDIES_PER_USER = 20;

	/** 한 스터디에서 지금 쓸 수 있는 초대 수. 철회·만료·소진된 것은 세지 않는다 (사람이 정함, 2026-12-26). */
	public static final int USABLE_INVITATIONS_PER_STUDY = 10;

	/**
	 * 하루에 규칙을 바꿀 수 있는 횟수. 30번은 사람이 정했고(2027-01-01), 스터디마다 스터디 시간대의 날짜로 세는 것은 PR 판단 기록에 남겼다. 값이 달라지지
	 * 않은 저장은 세지 않는다.
	 */
	public static final int RULE_CHANGES_PER_DAY = 30;

	/**
	 * 시작일을 고를 수 있는 마지막 날: 오늘 스터디 일 + 이 일수. 첫날은 다음 스터디 일이다.
	 * 사람이 정했다 (2026-11-23, S05 세션 "다음 날~30일 뒤").
	 */
	public static final int START_DATE_MAX_DAYS_AHEAD = 30;

	/** 스터디 이름 길이 (앞뒤 공백을 뺀 글자 수). 스펙에 없어 S05 PR 판단 기록에 남겼다. */
	public static final int NAME_MAX_LENGTH = 50;

	/**
	 * 스터디 이름에 쓸 수 있는 문자. 줄바꿈과 글자 방향을 뒤집는 문자를 거절하는 것은 사람이 정했고(2026-12-26), 거절하는 문자의 정확한 범위는 PR 판단
	 * 기록에 남겼다. 이름은 디스코드 글, 푸시 알림, 공유 카드처럼 한 줄로 쓰는 글에 들어가서, 줄을 나누거나
	 * 뒤따르는 글자의 방향을 바꿔 다른 글처럼 보이게 하는 문자를 막는다: 제어 문자(줄바꿈, PostgreSQL의 TEXT에 넣을 수 없는 NUL 포함),
	 * 줄·문단 구분 문자(U+2028·2029), 유니코드의 방향 제어 문자(<a href="https://www.unicode.org/reports/tr9/">UAX #9</a>의 2장).
	 * 이모지를 잇는 문자(U+200D)는 막지 않는다. 화면의 검사({@code frontend/src/studies/studyName.ts})와 같은 문자다.
	 */
	public static final String NAME_PATTERN = "[^\\x00-\\x1F\\x7F-\\x9F\\u061C\\u200E\\u200F\\u2028-\\u202E\\u2066-\\u2069]*";

	private StudyLimits() {
	}

}
