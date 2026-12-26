package com.duskafka.studybot.appeal.web;

import com.duskafka.studybot.appeal.persistence.AppealType;
import com.duskafka.studybot.appeal.service.NewAppeal;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.validation.FourDigitYear;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 이의 신청 요청 (S22 만들 것 2). 종류에 맞는 대상 하나만 보낸다.
 *
 * @param type {@code JUDGMENT}(내 판정 정정) / {@code SELF_REPORT_OBJECTION}(다른 멤버의 수동 인증 반대)
 * @param studyDay {@code JUDGMENT}의 대상: 정정할 스터디 일. 늘 신청한 사람의 판정이다
 * @param selfReportId {@code SELF_REPORT_OBJECTION}의 대상: 반대할 수동 인증
 * @param reason 사유. 1000자까지. PostgreSQL의 TEXT에 넣을 수 없는 NUL 문자는 거절한다 (증거 링크도 같다)
 * @param evidenceUrl 증거 링크 (선택). {@code http}·{@code https}만, 공백 없이 2000자까지. 서버는 접속하지 않는다 (9.7).
 * 공백은 수동 인증의 증거 링크와 같게 본다 (유니코드 공백, U+001C~U+001F까지)
 */
record FileAppealRequest(@NotNull AppealType type, @Nullable @FourDigitYear LocalDate studyDay, @Nullable Long selfReportId,
		@NotBlank @Size(max = 1000) @Pattern(regexp = "[^\\x00]*") String reason,
		@Nullable @Size(max = 2000) @Pattern(regexp = "[Hh][Tt][Tt][Pp][Ss]?://[^\\s\\u0085\\p{Z}\\x00\\x1C-\\x1F]+") String evidenceUrl) {

	static final String JUDGMENT_TARGET_DETAIL = "판정 정정은 스터디 일(studyDay)만 보내 주세요.";

	static final String OBJECTION_TARGET_DETAIL = "수동 인증 반대는 수동 인증(selfReportId)만 보내 주세요.";

	NewAppeal toNewAppeal() {
		return switch (this.type) {
			case JUDGMENT -> {
				if (this.studyDay == null || this.selfReportId != null) {
					throw new BadRequestException(JUDGMENT_TARGET_DETAIL);
				}
				yield new NewAppeal.Judgment(this.studyDay, this.reason.strip(), this.evidenceUrl);
			}
			case SELF_REPORT_OBJECTION -> {
				if (this.selfReportId == null || this.studyDay != null) {
					throw new BadRequestException(OBJECTION_TARGET_DETAIL);
				}
				yield new NewAppeal.Objection(this.selfReportId, this.reason.strip(), this.evidenceUrl);
			}
		};
	}

}
