package com.duskafka.studybot.study.web;

import com.duskafka.studybot.study.service.StudyLimits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * {@code PATCH /api/studies/{id}} 요청 (api.md 4.4 '이름, 방장 위임'). 둘 중 하나는 있어야 한다.
 *
 * @param name 새 이름. 앞뒤 공백을 빼고 1~50자. 제어 문자, 줄·문단 구분 문자, 글자 방향을 바꾸는 문자는 거절한다 ({@link StudyLimits#NAME_PATTERN})
 * @param ownerUserId 방장을 넘길 멤버의 사용자 ID
 */
record UpdateStudyRequest(
		@Nullable @Size(min = 1, max = StudyLimits.NAME_MAX_LENGTH) @Pattern(regexp = StudyLimits.NAME_PATTERN) String name,
		@Nullable Long ownerUserId) {

	UpdateStudyRequest {
		name = name != null ? name.strip() : null;
	}

}
