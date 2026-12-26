package com.duskafka.studybot.auth.deletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 계정 삭제 참여자의 단계 확인 (결정 제안서 011 '단계와 순서'). 단계마다 정확히 하나가 있어야 하고, 단계 순서대로 부른다. */
class AccountDeletionParticipantsTest {

	@Test
	// S20에서 원장(메모 지우기) 한 칸을 더했다. 사람이 승인함 (2026-12-22 S20 세션 "한 칸 추가 승인").
	// S22에서 이의(사유 지우기, 열린 이의 닫기) 한 칸을 더했다. 사람이 승인함 (2026-12-22 S22 세션 "한 칸 추가 승인").
	// S30에서 디스코드(연결과 코드 지우기) 한 칸을 더했다. 사람이 승인함 (2026-12-25 S30 세션 "함께 지우기").
	@DisplayName("S15·S20·S22·S30: 참여자를 단계 순서(멤버십 → 이의 → 스터디 일 → 풀이 → 알림 → 디스코드 → 원장 → GitHub)로 줄 세운다")
	void ordersByPhase() {
		List<AccountDeletionParticipant> shuffled = new ArrayList<>();
		for (AccountDeletionPhase phase : AccountDeletionPhase.values()) {
			shuffled.addFirst(participant(phase));
		}

		List<AccountDeletionParticipant> ordered = AccountDeletionParticipants.ordered(shuffled);

		assertThat(ordered).extracting(AccountDeletionParticipant::phase)
			.containsExactly(AccountDeletionPhase.MEMBERSHIPS, AccountDeletionPhase.APPEALS, AccountDeletionPhase.STUDY_DAYS,
					AccountDeletionPhase.SOLVES, AccountDeletionPhase.NOTIFICATIONS, AccountDeletionPhase.DISCORD,
					AccountDeletionPhase.LEDGER, AccountDeletionPhase.GITHUB);
	}

	@Test
	@DisplayName("S15: 빠진 단계가 있으면 기동하지 않는다 (지울 데이터를 남기지 않게)")
	void missingPhaseFailsStartup() {
		List<AccountDeletionParticipant> participants = Arrays.stream(AccountDeletionPhase.values())
			.filter(phase -> phase != AccountDeletionPhase.SOLVES)
			.map(AccountDeletionParticipantsTest::participant)
			.toList();

		assertThatThrownBy(() -> AccountDeletionParticipants.ordered(participants))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SOLVES");
	}

	@Test
	@DisplayName("S15: 한 단계에 참여자가 둘이면 기동하지 않는다 (순서가 모호해지지 않게)")
	void duplicatePhaseFailsStartup() {
		List<AccountDeletionParticipant> participants = new ArrayList<>(
				Arrays.stream(AccountDeletionPhase.values()).map(AccountDeletionParticipantsTest::participant).toList());
		participants.add(participant(AccountDeletionPhase.GITHUB));

		assertThatThrownBy(() -> AccountDeletionParticipants.ordered(participants))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("GITHUB");
	}

	private static AccountDeletionParticipant participant(AccountDeletionPhase phase) {
		return new AccountDeletionParticipant() {

			@Override
			public AccountDeletionPhase phase() {
				return phase;
			}

			@Override
			public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
				return Optional.empty();
			}

		};
	}

}
