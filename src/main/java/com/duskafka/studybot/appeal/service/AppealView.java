package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.verification.ObjectedSelfReport;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 화면에 보여 줄 이의 하나.
 *
 * @param appeal 이의
 * @param studyDay 판정이나 수동 인증의 스터디 일
 * @param applicant 신청자
 * @param target 판정이 바뀔 수 있는 멤버. 판정 정정이면 신청자와 같다
 * @param decider 결정한 방장. 열려 있거나 자동으로 닫혔으면 {@code null}
 * @param selfReport 반대할 수동 인증. 판정 정정이거나 지워졌으면 {@code null}
 * @param ownerRelated 방장 본인 건인지 (R11, OD-12)
 */
public record AppealView(AppealRow appeal, LocalDate studyDay, UserProfile applicant, UserProfile target,
		@Nullable UserProfile decider, @Nullable ObjectedSelfReport selfReport, boolean ownerRelated) {

}
