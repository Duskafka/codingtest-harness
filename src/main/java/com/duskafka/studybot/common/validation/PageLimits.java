package com.duskafka.studybot.common.validation;

/**
 * 목록 API가 받는 쪽 번호의 한도. 목록 API마다 쪽 크기의 한도는 따로 정한다.
 */
public final class PageLimits {

	/**
	 * 쪽 번호의 최댓값. 쪽 크기(100 이하)와 곱해도 정수 범위 안이고, 이보다 뒤에는 볼 것이 없을 만큼 크다. 한도가 없으면 건너뛸 행 수가 정수 범위를
	 * 넘어 500이 된다.
	 */
	public static final int MAX_PAGE = 100_000;

	private PageLimits() {
	}

}
