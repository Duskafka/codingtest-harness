package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.progress.DaySelfReports;
import com.duskafka.studybot.progress.DaySelfReports.DaySelfReport;
import com.duskafka.studybot.progress.service.StudyDayStatus.RecentSolve;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyDays;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 그날의 수동 인증 (R7, S22). 그날 상세의 최근 풀이는 {@link StudyDayStatusService#RECENT_SOLVES_LIMIT}개까지라 풀이가 많은 날에는 수동
 * 인증이 빠진다. 빠진 것에도 반대할 수 있도록 수동 인증만 페이지로 모두 준다 (사람이 정함 2026-12-22 S22 세션 "S23 전에 작은 PR").
 */
@Service
@RequiredArgsConstructor
public class DaySelfReportService {

	private final StudyAccess studyAccess;

	private final StudyDays studyDays;

	private final DaySelfReports daySelfReports;

	private final UserDirectory userDirectory;

	/**
	 * 그날 센 수동 인증을 최근 풀이와 같은 모양으로. 멤버가 아니면 404, 그날 상세를 볼 수 없는 날이면 400이다 ({@link StudyDays#load}).
	 * 목록과 전체 수, 이름을 한 스냅샷에서 읽는다 ({@link StudyDayStatusService}와 같은 까닭).
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Page<RecentSolve> list(long studyId, long userId, LocalDate studyDay, int page, int size) {
		this.studyAccess.requireMember(studyId, userId);
		this.studyDays.load(studyId, studyDay);
		Page<DaySelfReport> reports = this.daySelfReports.acceptedOn(studyId, studyDay, page, size);
		Map<Long, UserProfile> profiles = this.userDirectory
			.profilesOf(reports.stream().map(DaySelfReport::userId).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(UserProfile::userId, Function.identity()));
		return reports.map(report -> {
			UserProfile profile = profiles.get(report.userId());
			if (profile == null) {
				throw new IllegalStateException("사용자가 없어요: " + report.userId());
			}
			return new RecentSolve(report.userId(), profile.login(), report.platform(), report.problemNo(),
					report.title(), report.source(), report.receivedAt(), report.evidence());
		});
	}

}
