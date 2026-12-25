package com.duskafka.studybot.progress;

import com.duskafka.studybot.progress.service.ExemptionResult;
import com.duskafka.studybot.progress.service.ExemptionService;
import com.duskafka.studybot.progress.service.StudyDayStatus;
import com.duskafka.studybot.progress.service.StudyDayStatus.MemberStatus;
import com.duskafka.studybot.progress.service.StudyDayStatusService;
import com.duskafka.studybot.study.MembershipRole;
import com.duskafka.studybot.study.MyStudyDays;
import com.duskafka.studybot.study.MyStudyDays.MyStudyDay;
import com.duskafka.studybot.study.PenaltyType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 멤버가 웹 밖에서 자기 스터디를 보고 면제권을 쓰는 곳 (S30 디스코드 {@code /현황}·{@code /면제}, 5.15). discord가 부른다 (discord → progress,
 * architecture.md 4.2). 권한과 계산은 웹 API와 같은 서비스가 하므로 거절하는 예외와 문장도 같다: 멤버가 아니면 404 (T19).
 *
 * <p>discord는 study에 의존하지 않아서(4.2) study의 타입을 내보내지 않는다.
 */
@Component
@RequiredArgsConstructor
public class MyStudies {

	/** 한 번에 읽는 스터디 수 (목록 API의 가장 큰 페이지와 같음). */
	private static final int PAGE_SIZE = 50;

	private final MyStudyDays myStudyDays;

	private final StudyDayStatusService statusService;

	private final ExemptionService exemptionService;

	/** 탈퇴하지 않은 내 스터디 모두. 최근에 가입한 것부터고, 닫힌 스터디도 들어 있다. */
	@Transactional(readOnly = true)
	public List<MyStudy> of(long userId) {
		List<MyStudy> studies = new ArrayList<>();
		Page<MyStudyDay> page;
		int number = 0;
		do {
			page = this.myStudyDays.page(userId, number++, PAGE_SIZE);
			page.forEach(study -> studies.add(new MyStudy(study.studyId(), study.name(), ZoneId.of(study.timezone()),
					study.studyDay(), study.closingDay())));
		}
		while (page.hasNext());
		return studies;
	}

	/**
	 * 오늘 현황. {@code GET /api/studies/{id}/today}(화면 6)와 같은 값이다. 최근 풀이만 뺐다. 멤버가 아니면 404다.
	 *
	 * <p>트랜잭션 안에서 부르지 않는다. {@link StudyDayStatusService}가 한 스냅샷에서 읽으려고 격리 수준을 정하는데, 바깥 트랜잭션이 있으면 따르지 못한다.
	 */
	public StudyToday today(long studyId, long userId) {
		StudyDayStatus status = this.statusService.today(studyId, userId);
		List<TodayMember> members = status.members().stream().map(member -> todayMember(member, userId)).toList();
		return new StudyToday(status.day().studyDay(), status.day().endsAt(), status.day().restDay(),
				status.day().inSeason(), status.day().dailyGoal(), status.day().exemptionsPerSeason(),
				status.day().penaltyType() == PenaltyType.DEPOSIT_REFUND, members);
	}

	private static TodayMember todayMember(MemberStatus member, long userId) {
		return new TodayMember(member.login(), member.userId() == userId, member.role() == MembershipRole.OWNER,
				member.progress(), member.result(), member.solvedCount(), member.exemptionUsed(),
				member.exemptionsRemaining(), member.failCount(), member.fineTotal(), member.selfReportRatio());
	}

	/**
	 * 오늘 면제권을 쓴다. {@code POST /api/studies/{id}/exemptions}와 규칙과 거절이 같다. 이미 썼으면 그대로 두고 같은 값을 돌려준다.
	 *
	 * @param requestedAt 사용자가 요청한 시각. 이 시각이 속한 스터디 일이 지금 오늘이 아니면 거절한다 ({@link ExemptionService#useOnDayOf})
	 */
	@Transactional
	public UsedExemption useExemption(long studyId, long userId, Instant requestedAt) {
		ExemptionResult result = this.exemptionService.useOnDayOf(studyId, userId, requestedAt);
		return new UsedExemption(result.studyDay(), result.exemptionsPerSeason(),
				Objects.requireNonNull(result.exemptionsRemaining()));
	}

	/**
	 * 내 스터디 하나.
	 *
	 * @param studyId 스터디 ID
	 * @param name 이름. 사용자가 정한 글이라 보이는 곳에 맞게 이스케이프한다
	 * @param zoneId 스터디 시간대
	 * @param studyDay 지금 시각이 속한 스터디 일
	 * @param closingDay 닫히는 날 (S23). 닫기를 예약하지 않았으면 {@code null}
	 */
	public record MyStudy(long studyId, String name, ZoneId zoneId, LocalDate studyDay,
			@Nullable LocalDate closingDay) {

		public MyStudy {
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(zoneId, "zoneId");
			Objects.requireNonNull(studyDay, "studyDay");
		}

		/** 지금 닫힌 스터디인지: 닫히는 날이 끝났다 (R14). */
		public boolean closed() {
			return this.closingDay != null && this.studyDay.isAfter(this.closingDay);
		}

	}

	/**
	 * 스터디 하나의 오늘 현황.
	 *
	 * @param studyDay 오늘 스터디 일
	 * @param endsAt 그날이 끝나는 시각 (마감)
	 * @param restDay 쉬는 요일인지
	 * @param inSeason 기수 안인지. 기수 밖이면 아무도 판정하지 않는다
	 * @param dailyGoal 하루 목표
	 * @param exemptionsPerSeason 기수당 면제권
	 * @param depositRefund 벌금 방식이 보증금 환급인지. 참이면 {@code fineTotal}은 보증금에서 깎일 금액이다
	 * @param members 오늘 멤버였던 사람들 (가입 순서)
	 */
	public record StudyToday(LocalDate studyDay, Instant endsAt, boolean restDay, boolean inSeason, int dailyGoal,
			int exemptionsPerSeason, boolean depositRefund, List<TodayMember> members) {

		public StudyToday {
			Objects.requireNonNull(studyDay, "studyDay");
			Objects.requireNonNull(endsAt, "endsAt");
			members = List.copyOf(members);
		}

		/** 그 상태인 멤버 수. 화면 6의 요약과 같다. */
		public long count(MemberDayStatus status) {
			return this.members.stream().filter(member -> member.progress().status() == status).count();
		}

	}

	/**
	 * 멤버 하나의 오늘.
	 *
	 * @param login GitHub 로그인 이름
	 * @param me 보는 사람인지
	 * @param owner 방장인지
	 * @param progress 지금 센 수로 정한 상태
	 * @param result 판정 결과. 판정 전이면 {@code null}. 있으면 {@code progress}보다 먼저 보여 준다
	 * @param solvedCount 오늘 센 문제 수
	 * @param exemptionUsed 오늘 면제권을 썼는지. 목표를 채워도 참이다
	 * @param exemptionsRemaining 이번 기수에 남은 면제권. 기수 밖이면 {@code null}
	 * @param failCount 이번 기수에 실패한 날 수. 기수 밖이거나 벌금 방식이 '없음'이면 {@code null}
	 * @param fineTotal 실패한 날 수 × 1회 금액(원). {@code failCount}가 없으면 {@code null}
	 * @param selfReportRatio 이번 기수에 센 풀이 중 수동 인증의 비율 (0~1). 보는 사람이 방장일 때만 있다
	 */
	public record TodayMember(String login, boolean me, boolean owner, MemberDayProgress progress,
			@Nullable JudgmentResult result, int solvedCount, boolean exemptionUsed,
			@Nullable Integer exemptionsRemaining, @Nullable Integer failCount, @Nullable Integer fineTotal,
			@Nullable Double selfReportRatio) {

		public TodayMember {
			Objects.requireNonNull(login, "login");
			Objects.requireNonNull(progress, "progress");
		}

	}

	/**
	 * 면제권을 쓴 뒤의 상태.
	 *
	 * @param studyDay 면제권을 쓴 스터디 일 (오늘)
	 * @param perSeason 기수당 면제권
	 * @param remaining 이번 기수에 남은 면제권
	 */
	public record UsedExemption(LocalDate studyDay, int perSeason, int remaining) {

		public UsedExemption {
			Objects.requireNonNull(studyDay, "studyDay");
		}

	}

}
