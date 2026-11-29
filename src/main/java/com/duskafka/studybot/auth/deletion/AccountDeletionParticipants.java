package com.duskafka.studybot.auth.deletion;

import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 계정 삭제 참여자를 단계 순서로 줄 세운다 (결정 제안서 011 '단계와 순서'). 단계마다 정확히 하나여야 한다. 빠지면 그 모듈의 개인정보가
 * 남고, 겹치면 순서가 모호해지니 앱이 뜨지 않게 한다 ({@code GithubEventHandlers#requireAllEvents}와 같은 방식).
 */
final class AccountDeletionParticipants {

	private AccountDeletionParticipants() {
	}

	static List<AccountDeletionParticipant> ordered(List<AccountDeletionParticipant> participants) {
		Map<AccountDeletionPhase, List<AccountDeletionParticipant>> byPhase = new EnumMap<>(AccountDeletionPhase.class);
		for (AccountDeletionParticipant participant : participants) {
			byPhase.computeIfAbsent(participant.phase(), phase -> new ArrayList<>()).add(participant);
		}
		List<String> problems = new ArrayList<>();
		List<AccountDeletionParticipant> ordered = new ArrayList<>();
		for (AccountDeletionPhase phase : AccountDeletionPhase.values()) {
			List<AccountDeletionParticipant> found = byPhase.getOrDefault(phase, List.of());
			if (found.isEmpty()) {
				problems.add(phase + " 없음");
			}
			else if (found.size() > 1) {
				problems.add(phase + " 여럿 " + found.stream().map(p -> p.getClass().getName()).toList());
			}
			else {
				ordered.add(found.getFirst());
			}
		}
		if (!problems.isEmpty()) {
			throw new IllegalStateException("계정 삭제 참여자는 단계마다 하나여야 해요: " + String.join(", ", problems));
		}
		return List.copyOf(ordered);
	}

}
