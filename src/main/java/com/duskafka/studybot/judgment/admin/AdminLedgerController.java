package com.duskafka.studybot.judgment.admin;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.judgment.LedgerBackfill;
import com.duskafka.studybot.judgment.LedgerBackfillSummary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 도구: P1 기간의 실패를 원장으로 옮기기 (S20 만들 것 3, 사람이 정함 2026-12-21 S20 세션 "관리자 명령"). 관리자 판별은 보안 설정이 한다
 * (결정 제안서 012). 판정을 읽어 원장에 쓰는 일이라 둘을 모두 아는 judgment에 둔다 (architecture.md 4.2).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminLedgerController {

	private final LedgerBackfill ledgerBackfill;

	/** 모든 스터디의 실패 가운데 CHARGE가 없는 것을 옮긴다. 200과 옮긴 수·건너뛴 수·오류 수를 돌려준다. 여러 번 불러도 안전하다. */
	@PostMapping("/admin/ledger/backfill")
	LedgerBackfillSummary backfill(@AuthenticationPrincipal LoginUser admin) {
		log.info("관리자가 실패를 원장으로 옮겨요: admin={}", admin.userId());
		return this.ledgerBackfill.run();
	}

}
