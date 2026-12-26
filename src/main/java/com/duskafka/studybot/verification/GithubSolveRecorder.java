package com.duskafka.studybot.verification;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.verification.persistence.SolveRecordRepository;
import com.duskafka.studybot.verification.persistence.SolveSource;
import com.duskafka.studybot.verification.persistence.SolveStatus;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * push 커밋에서 문제를 식별해 풀이 기록을 남긴다 (5.3 'push 처리 순서' 3·4·6, 5.4, S08 만들 것 2~6).
 *
 * <p>커밋마다
 * <ol>
 * <li>메시지와 추가·수정 파일 경로를 파서에 넣는다 ({@link ProblemParser}).</li>
 * <li>식별한 문제마다 {@code CONFIRMED} 기록을 넣는다. 같은 사용자·커밋·문제가 이미 있으면 무시한다. 새로 생겼으면 배정 연결 지점을
 * 부른다 ({@link StudyDayAssignment}, S09가 채움).</li>
 * <li>문제를 하나도 식별하지 못했고, 식별하지 못한 풀이 파일 중 경로 접두사 안의 것이 있으면 그 첫 파일로 확인 대기 기록 하나를
 * 넣는다 (커밋마다 하나, 사람이 정함, 2026-11-24 S08 세션 "커밋마다 하나"). 5.4 흐름도의 단위가 커밋 하나라서다.
 * 문제를 식별한 커밋에 남은 파일은 확인 대기로 남기지 않는다. 너무 긴 경로({@link ProblemParser#MAX_PATH_BYTES})는 풀이로도 확인 대기로도
 * 남기지 않고 개수만 경고 로그에 남긴다.</li>
 * </ol>
 *
 * <p>push 하나에서 넣는 기록은 풀이와 확인 대기를 합쳐 {@value #MAX_RECORDS_PER_PUSH}개까지다. 수신함 워커는 한 번에 하나씩 처리해서, 아주 큰
 * push 하나가 다른 사람의 push를 오래 기다리게 하지 못하게 한다. payload에 담긴 순서대로 넣고, 넘친 것은 개수만 경고 로그에 남긴다.
 *
 * <p>인정 시각은 넘겨받은 수신 시각이다. 처리하는 시각을 쓰지 않는다 (R3, D5). 누락 복구가 재전송을 요청해 받은 push는 원래 전달 시각이
 * 넘어오고, 출처를 {@code RECOVERY}로 남긴다 (R3, S19 만들 것 2). 기록에는 원본 경로와 파서 버전을 남기고, 커밋 메시지와
 * 작성자 정보는 남기지 않는다 (R16, 9.8).
 *
 * <p>호출하는 쪽의 트랜잭션 안에서만 부른다. push라면 수신함 상태(PROCESSED)와 풀이 기록, 배정이 한 트랜잭션으로 커밋되거나 함께
 * 롤백된다 (5.3 P1·P2 "처리 결과 반영과 상태 PROCESSED를 한 트랜잭션으로", pseudocode {@code recordSolve}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GithubSolveRecorder {

	/** push 하나에서 넣는 기록 수의 한도 (사람이 정함, 2026-12-26). 이미 있던 기록도 센다. 그래야 같은 push가 다시 와도 넘친 것이 더 들어가지 않는다. */
	static final int MAX_RECORDS_PER_PUSH = 5_000;

	private final SolveRecordRepository solveRecords;

	private final StudyDayAssignment studyDayAssignment;

	private final DailyStats dailyStats;

	@Transactional(propagation = Propagation.MANDATORY)
	public RecordedSolves record(GithubPush push) {
		warnIfPathsAreTooLong(push);
		PathPrefix prefix = PathPrefix.of(push.pathPrefix());
		int confirmed = 0;
		int pending = 0;
		int candidates = 0;
		for (GithubCommit commit : push.commits()) {
			ParsedCommit parsed = ProblemParser.parse(commit.message(), commit.changedPaths());
			if (parsed.problems().isEmpty()) {
				Optional<String> pendingPath = parsed.unidentifiedPaths().stream().filter(prefix::contains).findFirst();
				if (pendingPath.isPresent()) {
					candidates++;
					if (candidates <= MAX_RECORDS_PER_PUSH && insertPending(push, commit, pendingPath.get())) {
						pending++;
					}
				}
				continue;
			}
			for (IdentifiedProblem problem : parsed.problems()) {
				candidates++;
				if (candidates <= MAX_RECORDS_PER_PUSH && insertConfirmed(push, commit, problem)) {
					confirmed++;
				}
			}
		}
		if (candidates > MAX_RECORDS_PER_PUSH) {
			log.warn("push 하나에서 넣는 기록 수를 넘어 나머지는 남기지 않아요: inbox={}, 한도={}, 남기지 않은 수={}", push.inboxId(),
					MAX_RECORDS_PER_PUSH, candidates - MAX_RECORDS_PER_PUSH);
		}
		// 식별 실패율은 처음 기록한 순간의 결과로 센다 (S24). 이 트랜잭션이 되돌아가면 다시 처리할 때 세니 커밋한 뒤에 센다
		this.dailyStats.countAfterCommit(DailyStat.SOLVES_CONFIRMED_AT_FIRST, confirmed);
		this.dailyStats.countAfterCommit(DailyStat.SOLVES_PENDING_AT_FIRST, pending);
		return new RecordedSolves(confirmed, pending);
	}

	/** 너무 긴 경로는 확인 대기로도 남지 않는다. 사람이 "왜 인정되지 않았나"를 찾을 수 있게 개수만 남긴다 (경로는 남기지 않는다). */
	private static void warnIfPathsAreTooLong(GithubPush push) {
		long tooLong = push.commits().stream().flatMap(commit -> commit.changedPaths().stream()).filter(ProblemParser::isTooLong)
			.count();
		if (tooLong > 0) {
			log.warn("경로가 너무 길어 무시한 파일이 있어요: inbox={}, 파일 수={}", push.inboxId(), tooLong);
		}
	}

	private static String source(GithubPush push) {
		return (push.recovered() ? SolveSource.RECOVERY : SolveSource.GITHUB).name();
	}

	private boolean insertConfirmed(GithubPush push, GithubCommit commit, IdentifiedProblem problem) {
		ProblemRef ref = problem.ref();
		Optional<Long> id = solveRecords.insertGithubIfAbsent(source(push), push.userId(), ref.platform().name(), ref.problemNo(),
				problem.title(), push.receivedAt(), commit.sha(), push.repoId(), push.inboxId(), problem.rawPath(),
				ProblemParser.VERSION, SolveStatus.CONFIRMED.name());
		id.ifPresent(solveRecordId -> studyDayAssignment.assign(new SolveToAssign(solveRecordId, push.userId(),
				ref.platform().name(), ref.problemNo(), push.receivedAt())));
		return id.isPresent();
	}

	private boolean insertPending(GithubPush push, GithubCommit commit, String rawPath) {
		return solveRecords
			.insertGithubIfAbsent(source(push), push.userId(), null, null, null, push.receivedAt(), commit.sha(), push.repoId(),
					push.inboxId(), rawPath, ProblemParser.VERSION, SolveStatus.PENDING_IDENTIFICATION.name())
			.isPresent();
	}

}
