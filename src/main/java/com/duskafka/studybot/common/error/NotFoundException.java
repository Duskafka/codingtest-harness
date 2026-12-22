package com.duskafka.studybot.common.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 대상이 없음 → 404 problem+json.
 * {@code detail}은 그대로 응답에 실리므로, 사용자에게 보여도 되는 문장만 넣는다 (내부 식별자·쿼리·비밀값 금지).
 */
public class NotFoundException extends ErrorResponseException {

	public NotFoundException(String detail) {
		super(HttpStatus.NOT_FOUND, ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail), null);
	}

	/**
	 * @param code 프론트가 상황을 구분하는 고정 코드 ({@link ConflictException}과 같은 {@code code} 속성)
	 * @param detail 사용자에게 보여도 되는 문장
	 */
	public NotFoundException(String code, String detail) {
		this(detail);
		getBody().setProperty(ConflictException.CODE_PROPERTY, code);
	}

}
