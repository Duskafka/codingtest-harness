package com.duskafka.studybot.verification;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.progress.SelfReportCounting;
import com.duskafka.studybot.progress.UncountedSelfReport;
import com.duskafka.studybot.verification.persistence.SelfReportRef;
import com.duskafka.studybot.verification.persistence.SelfReportRepository;
import com.duskafka.studybot.verification.persistence.SelfReportStatus;
import com.duskafka.studybot.verification.persistence.SolveRecordRepository;
import com.duskafka.studybot.verification.service.SelfReportService;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의가 수동 인증을 읽고 거부하는 곳 (S22 만들 것 3·7·9, R7, R11). appeal이 부른다 (appeal → verification, architecture.md 4.2). 권한과
 * 기한은 appeal이 확인한다.
 *
 * <p>잠금 순서는 철회와 같다: 수동 인증 → 풀이 기록 → 멤버 일 (결정 제안서 017).
 */
@Component
@RequiredArgsConstructor
public class SelfReportObjections {

	/**
	 * 이의 화면에 보여 줄 받은 풀이의 최대 수. 이틀치라 보통 몇 개다. 레포를 통째로 옮긴 날처럼 아주 많을 때만 늦게 받은 것을 남기고 자른다. 마감
	 * 무렵과 그 뒤에 온 풀이가 판단할 근거다.
	 */
	static final int RECEIVED_LIMIT = 50;

	private final SelfReportRepository selfReports;

	private final SolveRecordRepository solveRecords;

	private final SelfReportCounting selfReportCounting;

	private final Clock clock;

	/** 이 스터디의 수동 인증. 다른 스터디의 것이거나 없으면 빈 값이다 (T19). */
	@Transactional(readOnly = true)
	public Optional<ObjectedSelfReport> find(long studyId, long selfReportId) {
		return this.selfReports.findObjected(selfReportId, studyId);
	}

	/** 이의함에 보여 줄 수동 인증들. 쿼리 한 번이다. 없는 ID는 빠진다. */
	@Transactional(readOnly = true)
	public List<ObjectedSelfReport> findAll(Collection<Long> selfReportIds) {
		return selfReportIds.isEmpty() ? List.of() : this.selfReports.findObjected(selfReportIds);
	}

	/**
	 * 반대할 수동 인증을 잠그고 아직 인정 상태인지 확인한다. 같은 수동 인증에 대한 신청은 이 잠금으로 한 줄로 선다.
	 *
	 * @throws ConflictException {@code SELF_REPORT_NOT_ACCEPTED}: 이미 철회했거나 반대가 인정됨
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockAccepted(long selfReportId) {
		if (!isAccepted(this.selfReports.lockStatus(selfReportId))) {
			throw new ConflictException(SelfReportService.NOT_ACCEPTED_CODE, SelfReportService.NOT_ACCEPTED_DETAIL);
		}
	}

	/**
	 * 인정된 반대의 수동 인증을 거부한다: 풀이 기록을 {@code IGNORED}로 바꾸고, 그날 집계에서 빼고(같은 문제의 GitHub 풀이가 있으면 바꾸고), 수동
	 * 인증을 {@code REJECTED}로 바꾼다. 판정과 원장은 부르는 쪽이 이어서 고친다.
	 *
	 * @param decidedBy 결정한 방장
	 * @return 결정하기 전에 본인이 철회해서 인정 상태가 아니면 빈 값 (바꾼 것이 없음)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<RejectedSelfReport> reject(long studyId, long selfReportId, long decidedBy) {
		if (!isAccepted(this.selfReports.lockStatus(selfReportId))) {
			return Optional.empty();
		}
		ObjectedSelfReport report = this.selfReports.findObjected(selfReportId, studyId)
			.orElseThrow(() -> new IllegalStateException("이의의 수동 인증이 그 스터디에 없어요: " + selfReportId));
		Long solveRecordId = this.selfReports.findRef(selfReportId).map(SelfReportRef::solveRecordId).orElse(null);
		if (solveRecordId == null) {
			throw new IllegalStateException("인정된 수동 인증에 풀이 기록이 없어요: " + selfReportId);
		}
		this.solveRecords.ignoreSelfReport(solveRecordId, report.userId());
		UncountedSelfReport uncounted = this.selfReportCounting.uncountRejected(studyId, report.userId(),
				report.studyDay(), solveRecordId);
		this.selfReports.reject(selfReportId, decidedBy, this.clock.instant());
		return Optional.of(new RejectedSelfReport(uncounted.replaced(), uncounted.lockedVersion()));
	}

	/**
	 * 이 사람이 시각 범위({@code [from, to)}) 안에 GitHub으로 보낸 풀이 (이의 화면의 복구 근거, 만들 것 9). 늦게 받은
	 * {@value #RECEIVED_LIMIT}개까지를 받은 순서로 돌려준다. 수동 인증은 뺀다.
	 */
	@Transactional(readOnly = true)
	public List<ReceivedSolve> receivedSolves(long userId, Instant from, Instant to) {
		return this.solveRecords.findReceived(userId, from, to, Limit.of(RECEIVED_LIMIT))
			.reversed()
			.stream()
			.map(row -> new ReceivedSolve(row.source().name(), row.platform(), row.problemNo(), row.title(),
					row.receivedAt()))
			.toList();
	}

	private static boolean isAccepted(Optional<String> status) {
		return status.filter(SelfReportStatus.ACCEPTED.name()::equals).isPresent();
	}

}
