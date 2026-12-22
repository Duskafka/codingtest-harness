package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;

/**
 * 스터디의 원장 (S20 원장 조회): 기수, 멤버마다의 잔액, 원장 줄 한 페이지.
 *
 * @param studyId 스터디 ID
 * @param seasons 기수와 벌금 방식, 번호 순서
 * @param balances 멤버마다의 잔액. 지금 멤버와, 나갔지만 원장 줄이 있는 사람이다 (R14)
 * @param formerMembers 나갔고 원장 줄이 없는 사람. 방장이 뒤늦게 받은 돈을 적을 때 고른다. 보는 사람이 방장이 아니면 비어 있다
 * @param lines 원장 줄, 최근 것부터
 */
public record LedgerView(long studyId, List<SeasonPenalty> seasons, List<MemberBalance> balances,
		List<FormerMember> formerMembers, Page<LedgerLine> lines) {

	public LedgerView {
		seasons = List.copyOf(seasons);
		balances = List.copyOf(balances);
		formerMembers = List.copyOf(formerMembers);
		Objects.requireNonNull(lines, "lines");
	}

	/**
	 * 나갔고 원장 줄이 없는 사람.
	 *
	 * @param userId 사용자 ID
	 * @param login GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param deleted 계정을 삭제했는지
	 */
	public record FormerMember(long userId, String login, boolean deleted) {

	}

	/**
	 * 한 사람의 잔액. 낼 돈과 돌려받을 돈은 방향이 달라 따로 합한다 (사람이 정함, 2026-12-21 S20 세션 "방장이 기수를 고름").
	 *
	 * @param userId 사용자 ID
	 * @param login GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param avatarUrl 아바타 주소
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 벌금 방식 기수들의 낼 돈의 합. 음수면 더 낸 것이다. 시작한 벌금 방식 기수가 없으면 {@code null}
	 * @param amountRefundable 보증금 방식 기수들의 돌려받을 돈의 합. 음수면 그만큼 모자란 것이다. 시작한 보증금 방식 기수가 없으면
	 * {@code null}
	 * @param seasons 원장 줄이 있는 기수마다의 합, 기수 번호 순서
	 */
	public record MemberBalance(long userId, String login, @Nullable String avatarUrl, boolean active,
			boolean deleted, @Nullable Long amountOwed, @Nullable Long amountRefundable, List<SeasonBalance> seasons) {

		public MemberBalance {
			Objects.requireNonNull(login, "login");
			seasons = List.copyOf(seasons);
		}

		/** @param startedTypes 시작한 기수들의 벌금 방식 */
		static MemberBalance of(UserProfile profile, boolean active, List<PenaltyType> startedTypes,
				List<SeasonBalance> seasons) {
			return new MemberBalance(profile.userId(), profile.login(), profile.avatarUrl(), active, profile.deleted(),
					total(PenaltyType.FINE, startedTypes, seasons),
					total(PenaltyType.DEPOSIT_REFUND, startedTypes, seasons), seasons);
		}

		private static @Nullable Long total(PenaltyType type, List<PenaltyType> startedTypes,
				List<SeasonBalance> seasons) {
			if (!startedTypes.contains(type)) {
				return null;
			}
			return seasons.stream()
				.filter(season -> season.penaltyType() == type)
				.map(SeasonBalance::balance)
				.filter(Objects::nonNull)
				.mapToLong(Long::longValue)
				.sum();
		}

	}

}
