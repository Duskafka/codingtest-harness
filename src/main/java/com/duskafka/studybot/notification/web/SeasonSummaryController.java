package com.duskafka.studybot.notification.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.ledger.SeasonSettlements.MemberAmount;
import com.duskafka.studybot.ledger.SeasonSettlements.SeasonSettlement;
import com.duskafka.studybot.notification.season.SeasonSummaries;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummary;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummaryView;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 기수 요약 API (화면 14, S27 만들 것 5). 권한: 멤버. 권한 검사는 {@link SeasonSummaries}가 한다. api.md 4.4에 없는 경로라 S27 PR 스펙 변경 제안이다. */
@RestController
@RequiredArgsConstructor
class SeasonSummaryController {

	private final SeasonSummaries summaries;

	/**
	 * 정산이 확정된 기수의 요약.
	 *
	 * @param seq 기수 번호. 없으면 가장 최근에 확정된 기수. 확정된 그 기수가 없으면 404 {@code SEASON_SUMMARY_NOT_FOUND}
	 */
	@GetMapping("/api/studies/{studyId}/seasons/summary")
	SeasonSummaryResponse summary(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam(required = false) @Nullable Integer seq) {
		return SeasonSummaryResponse.from(this.summaries.view(studyId, loginUser.userId(), seq));
	}

	/**
	 * 기수 요약. 프론트가 쓰는 계약이라 S27 PR 판단 기록에 '꼭 봐 주세요'로 남긴다 (api.md 머리말).
	 *
	 * @param studyId 스터디 ID
	 * @param seq 기수 번호
	 * @param startDay 첫 스터디 일
	 * @param endDay 마지막 스터디 일 (포함)
	 * @param startedMembers 첫날에 멤버였던 사람 수
	 * @param completedMembers 그중 완주한 사람 수. 이어가기에서 그만한 멤버도 완주다
	 * @param completionPercent 완주율(%), 반올림
	 * @param totalSolves 기수 동안 이 스터디에서 센 풀이 수
	 * @param longestStreak 스터디에서 가장 긴 스트릭. 그 기수 안의 날만 센다. 누구의 것인지는 주지 않는다
	 * @param myLongestStreak 내 가장 긴 스트릭. 그 기수에 판정받은 날이 없으면 {@code null}
	 * @param settlement 확정할 때 남긴 기수 정산. 벌금 방식이 '없음'인 기수처럼 남긴 것이 없으면 {@code null}
	 * @param previousSeq 요약이 있는 앞 기수의 번호. 없으면 {@code null}
	 * @param nextSeq 요약이 있는 다음 기수의 번호. 없으면 {@code null}
	 */
	record SeasonSummaryResponse(long studyId, int seq, LocalDate startDay, LocalDate endDay, int startedMembers,
			int completedMembers, int completionPercent, long totalSolves, int longestStreak,
			@Nullable Integer myLongestStreak, @Nullable SeasonSettlementResponse settlement, @Nullable Integer previousSeq,
			@Nullable Integer nextSeq) {

		static SeasonSummaryResponse from(SeasonSummaryView view) {
			SeasonSummary summary = view.summary();
			return new SeasonSummaryResponse(summary.studyId(), summary.seq(), summary.startDay(), summary.endDay(),
					summary.starters(), summary.completers(), summary.completionPercent(), summary.totalSolves(),
					summary.longestStreak(), view.myLongestStreak(), SeasonSettlementResponse.from(view.settlement()),
					view.previousSeq(), view.nextSeq());
		}

	}

	/**
	 * 기수 정산. {@code GET /api/studies/{id}/settlements?period=SEASON}의 그 기수와 같은 값이다.
	 *
	 * @param createdAt 확정한 시각
	 * @param members 멤버마다의 금액
	 */
	record SeasonSettlementResponse(Instant createdAt, List<SeasonSettlementMember> members) {

		static @Nullable SeasonSettlementResponse from(@Nullable SeasonSettlement settlement) {
			return settlement == null ? null
					: new SeasonSettlementResponse(settlement.createdAt(),
							settlement.members().stream().map(SeasonSettlementMember::from).toList());
		}

	}

	/**
	 * 한 사람의 기수 정산.
	 *
	 * @param userId 사용자 ID
	 * @param login 지금의 GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 낼 돈(원). 음수면 더 낸 것이다. 벌금 방식 기수가 아니면 {@code null}
	 * @param amountRefundable 돌려받을 돈(원). 음수면 모자란 것이다. 보증금 방식 기수가 아니면 {@code null}
	 */
	record SeasonSettlementMember(long userId, String login, boolean active, boolean deleted, @Nullable Long amountOwed,
			@Nullable Long amountRefundable) {

		static SeasonSettlementMember from(MemberAmount member) {
			return new SeasonSettlementMember(member.userId(), member.login(), member.active(), member.deleted(),
					member.amountOwed(), member.amountRefundable());
		}

	}

}
