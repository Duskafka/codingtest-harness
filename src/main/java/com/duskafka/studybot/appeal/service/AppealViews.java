package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.judgment.AppealJudgments;
import com.duskafka.studybot.verification.ObjectedSelfReport;
import com.duskafka.studybot.verification.SelfReportObjections;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 이의에 이름·스터디 일·수동 인증을 붙인다. 쿼리는 이의 수와 상관없이 한 번씩이다 (architecture.md 6장 ⑤). */
@Component
@RequiredArgsConstructor
class AppealViews {

	private final UserDirectory userDirectory;

	private final AppealJudgments judgments;

	private final SelfReportObjections selfReports;

	/** @param ownerId 지금 방장. 열린 이의가 방장 본인 건인지 가린다 */
	List<AppealView> of(List<AppealRow> appeals, long ownerId) {
		if (appeals.isEmpty()) {
			return List.of();
		}
		Set<Long> userIds = new HashSet<>();
		for (AppealRow appeal : appeals) {
			userIds.add(appeal.requestedBy());
			userIds.add(appeal.targetUserId());
			if (appeal.decidedBy() != null) {
				userIds.add(appeal.decidedBy());
			}
		}
		Map<Long, UserProfile> profiles = this.userDirectory.profilesOf(userIds)
			.stream()
			.collect(Collectors.toMap(UserProfile::userId, Function.identity()));
		Map<Long, LocalDate> studyDays = this.judgments
			.studyDaysOf(appeals.stream().map(AppealRow::memberDayId).collect(Collectors.toSet()));
		Map<Long, ObjectedSelfReport> reports = this.selfReports
			.findAll(appeals.stream().map(AppealRow::selfReportId).filter(Objects::nonNull).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(ObjectedSelfReport::id, Function.identity()));
		return appeals.stream()
			.map(appeal -> new AppealView(appeal, required(studyDays, appeal.memberDayId()),
					required(profiles, appeal.requestedBy()), required(profiles, appeal.targetUserId()),
					appeal.decidedBy() == null ? null : required(profiles, appeal.decidedBy()),
					reportOf(reports, appeal.selfReportId()), appeal.isOwnerRelated(ownerId)))
			.toList();
	}

	private static @Nullable ObjectedSelfReport reportOf(Map<Long, ObjectedSelfReport> reports,
			@Nullable Long selfReportId) {
		return selfReportId == null ? null : reports.get(selfReportId);
	}

	private static <T> T required(Map<Long, T> values, long id) {
		T value = values.get(id);
		if (value == null) {
			throw new IllegalStateException("이의가 가리키는 행이 없어요: " + id);
		}
		return value;
	}

}
