package com.duskafka.studybot.verification.admin;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.verification.PendingSolveReanalysis;
import com.duskafka.studybot.verification.ReanalysisSummary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 도구: 확인 대기 풀이 다시 분석 (S15 만들 것 5, 5.4, 5.17 '확인 대기 풀이 다시 분석 (파서를 고친 뒤)'). 관리자 판별은 보안 설정이
 * 한다 (결정 제안서 012).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminSolveController {

	private final PendingSolveReanalysis reanalysis;

	/**
	 * 지정한 파서 버전보다 오래된 확인 대기를 지금 파서로 다시 분석한다. 200과 다룬 수·식별한 수·남긴 수·되돌린 수를 돌려준다. 버전이 없거나
	 * 1보다 작거나 지금 버전보다 크면 400이다.
	 */
	@PostMapping("/admin/solves/reanalysis")
	ReanalysisSummary reanalyze(@Valid @RequestBody ReanalysisRequest request, @AuthenticationPrincipal LoginUser admin) {
		log.info("관리자가 확인 대기를 다시 분석해요: admin={}, below={}", admin.userId(), request.parserVersionBelow());
		return this.reanalysis.reanalyze(request.parserVersionBelow());
	}

	/** @param parserVersionBelow 이 파서 버전보다 오래된 확인 대기만 다룬다 */
	record ReanalysisRequest(@NotNull @Min(1) Integer parserVersionBelow) {
	}

}
