package com.duskafka.studybot.verification;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.verification.persistence.SolveRecord;
import com.duskafka.studybot.verification.persistence.SolveRecordRepository;
import com.duskafka.studybot.verification.persistence.SolveStatus;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 확인 대기 풀이 다시 분석 (관리자 도구, S15 만들 것 5, 5.4 '파서를 고치면 확인 대기를 다시 분석하는 관리자 명령', 5.17). 지정한 파서 버전보다
 * 오래된 확인 대기를 지금 파서로 다시 분석한다.
 *
 * <ul>
 * <li>커밋 메시지와 바뀐 파일은 웹훅 원본에서 읽는다 ({@link CommitContents}). 원본을 이미 비웠으면(14일이 지남 R16, 하루에 남기는 한도를
 * 넘김 S18 후속) 남아 있는 원본 경로 하나로만 분석한다. 그래서 메시지 규칙(경로에서 번호 폴더를 찾는 규칙)은 원본이 남아 있을 때만 쓸 수 있다.</li>
 * <li>식별하면 확인 대기 행을 첫 문제로 채워 {@code CONFIRMED}로 바꾸고, 같은 커밋의 나머지 문제는 새 기록으로 넣는다 (push 때와 같은 모양,
 * {@link GithubSolveRecorder}). 그리고 원래 수신 시각으로 배정한다. 배정할 날이 이미 판정됐으면 S10 문제 지정처럼 409로 되돌리고 확인
 * 대기로 남긴다 ({@link StudyDayAssignment#assignIdentified}).</li>
 * <li>식별하지 못하면 파서 버전만 올린다. 같은 버전으로 다시 분석하지 않게 한다.</li>
 * <li>행마다 트랜잭션이다. 한 행이 실패해도 나머지는 한다. 대상은 ID 순서로 한 번씩만 본다(되돌린 행도 이번 호출에서 다시 보지 않음).</li>
 * </ul>
 */
@Slf4j
@Service
public class PendingSolveReanalysis {

	/** 한 번에 읽는 대상 ID 수. 대상은 모두 다루고, 읽기만 나눈다. */
	static final int PAGE_SIZE = 100;

	private final SolveRecordRepository solveRecords;

	private final CommitContents commitContents;

	private final StudyDayAssignment studyDayAssignment;

	private final TransactionTemplate transaction;

	PendingSolveReanalysis(SolveRecordRepository solveRecords, CommitContents commitContents,
			StudyDayAssignment studyDayAssignment, PlatformTransactionManager transactionManager) {
		this.solveRecords = solveRecords;
		this.commitContents = commitContents;
		this.studyDayAssignment = studyDayAssignment;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * 지금 파서({@link ProblemParser#VERSION})로 다시 분석한다.
	 *
	 * @param parserVersionBelow 이 버전보다 오래된 확인 대기만 다룬다 (1 이상, 지금 버전 이하)
	 * @throws BadRequestException 버전이 범위 밖
	 */
	public ReanalysisSummary reanalyze(int parserVersionBelow) {
		return reanalyze(parserVersionBelow, ProblemParser.VERSION);
	}

	/** 지금 파서 버전을 정해 다시 분석한다. 테스트가 더 높은 버전을 흉내 낼 때 쓴다 (지금 버전이 1이라 더 오래된 행을 만들 수 없다). */
	ReanalysisSummary reanalyze(int parserVersionBelow, int currentVersion) {
		if (parserVersionBelow < 1 || parserVersionBelow > currentVersion) {
			throw new BadRequestException("파서 버전은 1부터 지금 버전(" + currentVersion + ")까지예요.");
		}
		int examined = 0;
		int identified = 0;
		int unchanged = 0;
		int skipped = 0;
		long afterId = 0;
		while (true) {
			List<Long> ids = this.solveRecords.findPendingIdsBelow(parserVersionBelow, afterId, PAGE_SIZE);
			for (long id : ids) {
				Outcome outcome = reanalyzeOne(id, parserVersionBelow, currentVersion);
				switch (outcome) {
					case IDENTIFIED -> identified++;
					case UNCHANGED -> unchanged++;
					case SKIPPED -> skipped++;
					case GONE -> {
						continue;
					}
				}
				examined++;
			}
			if (ids.size() < PAGE_SIZE) {
				break;
			}
			afterId = ids.getLast();
		}
		ReanalysisSummary summary = new ReanalysisSummary(currentVersion, examined, identified, unchanged, skipped);
		log.info("확인 대기를 다시 분석했어요: {}", summary);
		return summary;
	}

	private Outcome reanalyzeOne(long id, int parserVersionBelow, int currentVersion) {
		try {
			return Objects.requireNonNull(
					this.transaction.execute(status -> reanalyzeLocked(id, parserVersionBelow, currentVersion)));
		}
		catch (RuntimeException ex) {
			// 배정할 날이 이미 판정됨(409) 등. 예외 메시지에 개인정보가 섞이지 않게 종류만 남긴다.
			log.info("다시 분석한 확인 대기를 되돌리고 남겨요: solve={}, reason={}", id, ex.getClass().getSimpleName());
			return Outcome.SKIPPED;
		}
	}

	private Outcome reanalyzeLocked(long id, int parserVersionBelow, int currentVersion) {
		if (this.solveRecords.lockPendingBelow(id, parserVersionBelow).isEmpty()) {
			return Outcome.GONE;
		}
		SolveRecord record = this.solveRecords.findById(id)
			.orElseThrow(() -> new IllegalStateException("잠근 풀이 기록이 없어요: " + id));
		ParsedCommit parsed = parse(record);
		if (parsed.problems().isEmpty()) {
			if (this.solveRecords.markReanalyzed(id, currentVersion) != 1) {
				throw new IllegalStateException("잠근 확인 대기의 파서 버전을 올리지 못했어요: " + id);
			}
			return Outcome.UNCHANGED;
		}
		IdentifiedProblem first = parsed.problems().getFirst();
		if (this.solveRecords.reidentify(id, first.ref().platform().name(), first.ref().problemNo(), first.title(),
				first.rawPath(), currentVersion) != 1) {
			throw new IllegalStateException("잠근 확인 대기를 채우지 못했어요: " + id);
		}
		assign(id, record, first);
		for (IdentifiedProblem other : parsed.problems().subList(1, parsed.problems().size())) {
			// 원래 기록의 출처(GITHUB·RECOVERY)를 그대로 둔다 (S19)
			Optional<Long> inserted = this.solveRecords.insertGithubIfAbsent(record.getSource().name(),
					record.getUserId(), other.ref().platform().name(), other.ref().problemNo(), other.title(), record.getReceivedAt(),
					record.getCommitSha(), record.getRepoId(), record.getInboxId(), other.rawPath(), currentVersion,
					SolveStatus.CONFIRMED.name());
			inserted.ifPresent(insertedId -> assign(insertedId, record, other));
		}
		return Outcome.IDENTIFIED;
	}

	/** 원본에서 커밋을 찾으면 그 메시지와 경로로, 없으면 원본 경로 하나로 분석한다. */
	private ParsedCommit parse(SolveRecord record) {
		Optional<GithubCommit> commit = record.getInboxId() == null || record.getCommitSha() == null ? Optional.empty()
				: this.commitContents.find(record.getInboxId(), record.getCommitSha());
		if (commit.isPresent()) {
			return ProblemParser.parse(commit.get().message(), commit.get().changedPaths());
		}
		return ProblemParser.parse("", record.getRawPath() == null ? List.of() : List.of(record.getRawPath()));
	}

	private void assign(long solveRecordId, SolveRecord record, IdentifiedProblem problem) {
		this.studyDayAssignment.assignIdentified(new SolveToAssign(solveRecordId, record.getUserId(),
				problem.ref().platform().name(), problem.ref().problemNo(), record.getReceivedAt()));
	}

	private enum Outcome {

		IDENTIFIED, UNCHANGED, SKIPPED,

		/** 잠그기 전에 확인 대기가 아니게 됐다 (멤버가 지정함 등). 다룬 수에 넣지 않는다. */
		GONE

	}

}
