package com.duskafka.studybot.notification.admin;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.notification.admin.NotificationStatusQuery.Filter;
import com.duskafka.studybot.notification.admin.NotificationStatusQuery.NotificationStatusPage;
import com.duskafka.studybot.notification.outbox.NotificationStatus;
import com.duskafka.studybot.notification.outbox.NotificationType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 도구: 알림 발송 상태 조회 (S15 만들 것 5, 5.17). 관리자 판별은 보안 설정이 한다 (결정 제안서 012). 실패 재시도는 P2다 (5.17).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminNotificationController {

	static final int MAX_PAGE_SIZE = 100;

	private final NotificationStatusQuery query;

	/**
	 * 알림의 발송 상태를 최근 것부터 보여 준다. 상태·종류·스터디·사용자로 거를 수 있다. 응답은 상태별 수({@code counts}, 상태 거르기는 빼고
	 * 셈)와 목록({@code items}), 쪽 정보({@code page}, {@code size}, {@code totalElements})다. 모르는 상태·종류나 범위 밖 쪽은 400이다.
	 */
	@GetMapping("/admin/notifications")
	NotificationStatusPage notifications(@RequestParam(required = false) @Nullable NotificationStatus status,
			@RequestParam(required = false) @Nullable NotificationType type,
			@RequestParam(required = false) @Nullable Long studyId,
			@RequestParam(required = false) @Nullable Long userId, @RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
			@AuthenticationPrincipal LoginUser admin) {
		log.info("관리자가 알림 발송 상태를 봐요: admin={}, status={}, type={}, study={}, user={}", admin.userId(), status,
				type, studyId, userId);
		return this.query.find(new Filter(status, type, studyId, userId), page, size);
	}

}
