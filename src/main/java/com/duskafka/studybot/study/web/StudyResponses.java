package com.duskafka.studybot.study.web;

import com.duskafka.studybot.study.MembershipRole;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonStatus;
import com.duskafka.studybot.study.SelfReportMode;
import com.duskafka.studybot.study.StudyMode;
import com.duskafka.studybot.study.persistence.ContinuationAnswer;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyStatus;
import com.duskafka.studybot.study.service.ContinuationQuestion;
import com.duskafka.studybot.study.service.StudyDetail;
import com.duskafka.studybot.study.service.StudyLimits;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 스터디 API 응답 본문 (프론트가 쓰는 계약이라 S05 PR 판단 기록 '꼭 봐 주세요'). 날짜는 {@code yyyy-MM-dd},
 * 하루 기준 시각은 {@code HH:mm}, 쉬는 요일은 월요일부터 순서대로 {@code DayOfWeek} 이름이다.
 */
final class StudyResponses {

	private StudyResponses() {
	}

	/**
	 * 스터디 상세 ({@code GET /api/studies/{id}}, 만들기·{@code PATCH}·{@code PUT /rules} 응답).
	 *
	 * @param id 스터디 ID
	 * @param name 이름
	 * @param mode 모드
	 * @param timezone 스터디 시간대 ID
	 * @param status 스터디 상태. 닫히는 날이 끝나면 판정 전이어도 {@code CLOSED}다 (S23)
	 * @param myRole 요청한 사람의 역할
	 * @param ownerUserId 방장의 사용자 ID
	 * @param memberCount 탈퇴하지 않은 멤버 수 (방장 포함)
	 * @param capacity 정원
	 * @param rule 지금 적용되는 규칙 (시작 전이면 첫 버전)
	 * @param upcomingRules 아직 적용되지 않은 예정 버전. 적용 시작일 순서이고 없으면 빈 배열이다. 각 버전은 그날부터의 규칙 전체다
	 * (R2: 다음 스터디 일부터 / 다음 기수부터, 사람이 정함 2026-11-24 "현재 규칙 + 예정된 변경")
	 * @param season 지금 기수 (시작 전이면 1기)
	 * @param firstStudyDay 스터디를 만든 시각이 속한 스터디 일. 그날 상세는 이날 전을 400으로 막아서 화면은 이날에 전날 링크를 두지
	 * 않는다. 기수 시작일과 다를 수 있다 (api.md 4.4 스터디 상세, 사람이 정함 2026-12-12 S16 PR #80 스펙 변경 제안 3)
	 * @param closingDay 닫히는 날 (S23). 방장이 닫기를 예약하지 않았으면 {@code null}이다. 이날까지는 평소대로이고, 이날이 끝나면
	 * {@code status}가 {@code CLOSED}다
	 * @param continuation 나에게 지금 열려 있는 이어가기 질문 (S27). 질문 기간이 아니거나, 방장이거나, 다음 기수가 없으면 {@code null}이다
	 */
	record StudyDetailResponse(long id, String name, StudyMode mode, String timezone, StudyStatus status,
			MembershipRole myRole, long ownerUserId, long memberCount, int capacity, RuleResponse rule,
			List<RuleResponse> upcomingRules, SeasonResponse season, LocalDate firstStudyDay,
			@Nullable LocalDate closingDay, @Nullable ContinuationResponse continuation) {

		static StudyDetailResponse from(StudyDetail detail) {
			var study = detail.study();
			return new StudyDetailResponse(study.getId(), study.getName(), study.getMode(), study.zoneId().getId(),
					detail.status(), detail.myRole(), study.getOwnerId(), detail.memberCount(), StudyLimits.CAPACITY,
					RuleResponse.from(detail.currentRule()),
					detail.upcomingRules().stream().map(RuleResponse::from).toList(),
					SeasonResponse.from(detail.currentSeason()), detail.firstStudyDay(), study.getClosingDay(),
					ContinuationResponse.from(detail.continuation()));
		}

	}

	/**
	 * 규칙 한 버전 (R1). {@code id}는 규칙을 바꿀 때 {@code basedOnRuleId}로 돌려보낸다. 예정 버전은 규칙을 바꿀 때마다 새로
	 * 만들어져 ID가 바뀐다.
	 */
	record RuleResponse(long id, LocalDate effectiveFrom, int dailyGoal, @JsonFormat(pattern = "HH:mm") LocalTime dayBoundary,
			int graceMinutes, List<DayOfWeek> restDays, PenaltyType penaltyType, int fineAmount,
			int exemptionsPerSeason, int reminderOffsetMinutes, SelfReportMode selfReportMode, int seasonLengthDays,
			boolean showFineAmount) {

		static RuleResponse from(StudyRule rule) {
			return new RuleResponse(rule.getId(), rule.getEffectiveFrom(), rule.getDailyGoal(), rule.getDayBoundary(),
					rule.getGraceMinutes(), List.copyOf(rule.restDays()), rule.getPenaltyType(), rule.getFineAmount(),
					rule.getExemptionsPerSeason(), rule.getReminderOffsetMinutes(), rule.getSelfReportMode(),
					rule.getSeasonLengthDays(), rule.isShowFineAmount());
		}

	}

	/**
	 * 이어가기 질문과 내 응답 (R13 '이어가기 확인', S27). {@code POST /seasons/next/confirm}으로 답한다.
	 *
	 * @param seasonSeq 끝나 가는 기수의 번호. 답할 때 그대로 돌려보낸다
	 * @param lastDay 그 기수의 마지막 스터디 일. 그만하면 이날까지 하고 탈퇴한다
	 * @param closesAt 이 시각 전까지 답을 바꿀 수 있다. 마지막 날이 끝나는 시각이다
	 * @param answer 내 응답: {@code CONTINUE}(이어가기) / {@code STOP}(그만). 답하지 않았으면 {@code null}이고 이어간다
	 */
	record ContinuationResponse(int seasonSeq, LocalDate lastDay, Instant closesAt, @Nullable ContinuationAnswer answer) {

		static @Nullable ContinuationResponse from(StudyDetail.@Nullable Continuation continuation) {
			if (continuation == null) {
				return null;
			}
			ContinuationQuestion question = continuation.question();
			return new ContinuationResponse(question.seasonSeq(), question.lastDay(), question.closesAt(),
					continuation.answer());
		}

	}

	/** 기수. {@code endDay}는 마지막 스터디 일(포함)이다. */
	record SeasonResponse(int seq, LocalDate startDay, LocalDate endDay, SeasonStatus status) {

		static SeasonResponse from(Season season) {
			return new SeasonResponse(season.getSeq(), season.getStartDay(), season.getEndDay(), season.getStatus());
		}

	}

}
