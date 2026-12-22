package com.duskafka.studybot.verification;

import com.duskafka.studybot.progress.DaySelfReports;
import com.duskafka.studybot.progress.SolveDetail.SelfReportEvidence;
import com.duskafka.studybot.verification.persistence.SelfReportRepository;
import com.duskafka.studybot.verification.persistence.SolveSource;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * progress의 조회 포트({@link DaySelfReports})를 수동 인증으로 구현한다 (R7, S22). 의존 방향은 verification → progress 그대로다
 * (architecture.md 4.2).
 */
@Component
@RequiredArgsConstructor
class DaySelfReportsProvider implements DaySelfReports {

	private final SelfReportRepository selfReports;

	@Override
	@Transactional(readOnly = true)
	public Page<DaySelfReport> acceptedOn(long studyId, LocalDate studyDay, int page, int size) {
		return this.selfReports.findAcceptedOn(studyId, studyDay, PageRequest.of(page, size))
			.map(row -> new DaySelfReport(row.userId(), row.platform().name(), row.problemNo(), row.title(),
					SolveSource.SELF_REPORT.name(), row.receivedAt(),
					new SelfReportEvidence(row.id(), row.evidenceUrl())));
	}

}
