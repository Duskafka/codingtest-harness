package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.validation.PageLimits;
import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.settlement.SettlementQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 정산 조회 API (api.md 4.4 "주간·기수 정산", S21 만들 것 2). 권한: 멤버. 권한 검사는 서비스가 한다. */
@RestController
@RequiredArgsConstructor
class SettlementController {

	private final SettlementQueryService settlementQueryService;

	/**
	 * 주간이나 기수 정산, 최근 것부터.
	 *
	 * @param period {@code WEEK}나 {@code SEASON}. 없거나 다르면 400
	 */
	@GetMapping("/api/studies/{studyId}/settlements")
	SettlementListResponse settlements(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam SettlementPeriod period, @RequestParam(defaultValue = "0") @Min(0) @Max(PageLimits.MAX_PAGE) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(LedgerController.MAX_PAGE_SIZE) int size) {
		return SettlementListResponse.from(studyId, period,
				this.settlementQueryService.page(studyId, loginUser.userId(), period, page, size));
	}

}
