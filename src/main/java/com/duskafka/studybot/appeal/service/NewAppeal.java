package com.duskafka.studybot.appeal.service;

import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** 새 이의. 종류마다 대상이 다르다. */
public sealed interface NewAppeal {

	/** 신청 사유. */
	String reason();

	/** 증거 링크. 없으면 {@code null}. */
	@Nullable String evidenceUrl();

	/**
	 * 본인 판정 정정 요청. 대상은 늘 신청한 사람의 그날 판정이라 사용자를 받지 않는다 (api.md 4.5 권한 표).
	 *
	 * @param studyDay 정정할 스터디 일
	 */
	record Judgment(LocalDate studyDay, String reason, @Nullable String evidenceUrl) implements NewAppeal {

		public Judgment {
			Objects.requireNonNull(studyDay, "studyDay");
			Objects.requireNonNull(reason, "reason");
		}

	}

	/**
	 * 다른 멤버의 수동 인증에 대한 반대.
	 *
	 * @param selfReportId 반대할 수동 인증
	 */
	record Objection(long selfReportId, String reason, @Nullable String evidenceUrl) implements NewAppeal {

		public Objection {
			Objects.requireNonNull(reason, "reason");
		}

	}

}
