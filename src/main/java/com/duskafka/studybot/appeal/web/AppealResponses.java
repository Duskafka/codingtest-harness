package com.duskafka.studybot.appeal.web;

import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.appeal.persistence.AppealStatus;
import com.duskafka.studybot.appeal.persistence.AppealType;
import com.duskafka.studybot.appeal.service.AppealDetail;
import com.duskafka.studybot.appeal.service.AppealPeriods;
import com.duskafka.studybot.appeal.service.AppealView;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.judgment.JudgedOutcome;
import com.duskafka.studybot.verification.ObjectedSelfReport;
import com.duskafka.studybot.verification.Platform;
import com.duskafka.studybot.verification.ReceivedSolve;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 이의 API의 응답 모양 (S22). api.md 4.4에 없어서 S22 PR에서 정했다 (사람이 확인, 사람이 정함 2026-12-17 PR #100).
 */
final class AppealResponses {

	private AppealResponses() {
	}

	/**
	 * 그날 내 판정의 정정을 신청할 수 있는 기간.
	 *
	 * @param fileBy 신청 기한 (판정 + 72시간. 반대가 인정돼 실패로 바뀐 날은 그 결정 + 72시간). 이 시각부터는 신청할 수 없고, 지났어도 그대로
	 * 준다. 혼자 쓰기 스터디이거나 실패로 판정된 날이 아니면 {@code null}
	 */
	record AppealFilingPeriodResponse(@Nullable Instant fileBy) {
	}

	/**
	 * 이의 하나.
	 *
	 * @param id 이의 ID
	 * @param type {@code JUDGMENT}(본인 판정 정정) / {@code SELF_REPORT_OBJECTION}(다른 멤버의 수동 인증 반대)
	 * @param status {@code OPEN}(결정을 기다림) / {@code ACCEPTED}(인정) / {@code REJECTED}(기각) / {@code EXPIRED}(결정 없이 닫힘:
	 * 7일이 지났거나, 신청자나 대상 멤버가 계정을 삭제함)
	 * @param studyDay 판정이나 수동 인증의 스터디 일
	 * @param applicant 신청자
	 * @param target 판정이 바뀔 수 있는 멤버. {@code JUDGMENT}면 신청자와 같다
	 * @param selfReport 반대할 수동 인증. {@code JUDGMENT}이거나 그 멤버가 계정을 삭제했으면 {@code null}
	 * @param reason 신청 사유. 신청자가 계정을 삭제했으면 {@code null}
	 * @param evidenceUrl 신청자의 증거 링크. 없거나 신청자가 계정을 삭제했으면 {@code null}
	 * @param ownerRelated '방장 본인 건': 방장이 신청자이거나 대상인 이의. 모든 멤버에게 보인다 (R11, OD-12)
	 * @param createdAt 신청 시각
	 * @param decideBy 결정 기한 (신청 + 7일). 이 시각까지 결정하지 않으면 자동 기각된다
	 * @param decidedBy 결정한 방장. 열려 있거나 결정 없이 닫혔으면 {@code null}
	 * @param decidedAt 결정하거나 닫힌 시각. 열려 있으면 {@code null}
	 * @param resultBefore 인정했을 때 고치기 전 판정. 기각했거나, 판정하기 전에 인정했거나, 그 전에 본인이 철회했으면 {@code null}
	 * @param resultAfter 인정했을 때 고친 뒤 판정. {@code resultBefore}와 같으면 판정은 그대로다
	 * @param replaced 뺀 수동 인증 대신 같은 문제의 GitHub 풀이를 셌는지
	 */
	record AppealResponse(long id, AppealType type, AppealStatus status, LocalDate studyDay, AppealPerson applicant,
			AppealPerson target, @Nullable AppealSelfReport selfReport, @Nullable String reason,
			@Nullable String evidenceUrl, boolean ownerRelated, Instant createdAt, Instant decideBy,
			@Nullable AppealPerson decidedBy, @Nullable Instant decidedAt, @Nullable JudgedOutcome resultBefore,
			@Nullable JudgedOutcome resultAfter, boolean replaced) {

		static AppealResponse from(AppealView view) {
			AppealRow appeal = view.appeal();
			UserProfile decider = view.decider();
			ObjectedSelfReport report = view.selfReport();
			return new AppealResponse(appeal.id(), appeal.type(), appeal.status(), view.studyDay(),
					AppealPerson.from(view.applicant()), AppealPerson.from(view.target()),
					report == null ? null : AppealSelfReport.from(report), appeal.reason(), appeal.evidenceUrl(),
					view.ownerRelated(), appeal.createdAt(), AppealPeriods.decideBy(appeal.createdAt()),
					decider == null ? null : AppealPerson.from(decider), appeal.decidedAt(), appeal.resultBefore(),
					appeal.resultAfter(), appeal.replaced());
		}

	}

	/**
	 * 이의에 나오는 사람.
	 *
	 * @param login GitHub 로그인 이름. 계정을 삭제했으면 익명 이름이다
	 * @param deleted 계정을 삭제했는지
	 */
	record AppealPerson(long userId, String login, @Nullable String avatarUrl, boolean deleted) {

		static AppealPerson from(UserProfile profile) {
			return new AppealPerson(profile.userId(), profile.login(), profile.avatarUrl(), profile.deleted());
		}

	}

	/** 반대할 수동 인증. 메모는 상세에만 있다. */
	record AppealSelfReport(long id, Platform platform, String problemNo, @Nullable String evidenceUrl) {

		static AppealSelfReport from(ObjectedSelfReport report) {
			return new AppealSelfReport(report.id(), report.platform(), report.problemNo(), report.evidenceUrl());
		}

	}

	/**
	 * 이의 상세. 방장이 판단할 때 보는 근거가 더 있다.
	 *
	 * @param appeal 목록과 같은 값
	 * @param selfReportMemo 반대할 수동 인증의 메모. 없으면 {@code null}. 그날 상세에는 없고 이 이의를 볼 수 있는 사람만 본다
	 * @param receivedSolves {@code JUDGMENT}면 신청자가 그날과 다음 날에 GitHub으로 보낸 풀이, 늦게 받은 50개까지를 받은 순서로 (복구 근거). 반대면 비어 있다
	 */
	record AppealDetailResponse(AppealResponse appeal, @Nullable String selfReportMemo,
			List<AppealReceivedSolve> receivedSolves) {

		static AppealDetailResponse from(AppealDetail detail) {
			ObjectedSelfReport report = detail.view().selfReport();
			return new AppealDetailResponse(AppealResponse.from(detail.view()), report == null ? null : report.memo(),
					detail.receivedSolves().stream().map(AppealReceivedSolve::from).toList());
		}

	}

	/**
	 * GitHub에서 받은 풀이 하나.
	 *
	 * @param source {@code GITHUB} / {@code RECOVERY}(웹훅이 실패해 누락 복구가 찾은 풀이)
	 * @param identified 문제를 식별했는지. 거짓이면 확인 대기이고 {@code platform}·{@code problemNo}가 {@code null}이다
	 * @param receivedAt 인정 시각 (R3)
	 */
	record AppealReceivedSolve(String source, boolean identified, @Nullable String platform, @Nullable String problemNo,
			@Nullable String title, Instant receivedAt) {

		static AppealReceivedSolve from(ReceivedSolve solve) {
			return new AppealReceivedSolve(solve.source(), solve.problemNo() != null, solve.platform(),
					solve.problemNo(), solve.title(), solve.receivedAt());
		}

	}

}
