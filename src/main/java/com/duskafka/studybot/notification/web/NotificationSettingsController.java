package com.duskafka.studybot.notification.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.time.QuietHours;
import com.duskafka.studybot.notification.settings.NotificationSettingsService;
import com.duskafka.studybot.notification.settings.NotificationSettingsService.PersonalSettings;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 개인 알림 설정 API (S28 만들 것 3): 두 번째 알림과 방해 금지 시간. 권한: 로그인. 경로에 사용자 ID가 없어 자기 것만 다룬다 (T19). 응답 모양은 프론트(화면 10)가 쓰는
 * 계약이라 S28 PR 판단 기록에 '꼭 봐 주세요'로 남긴다.
 */
@RestController
@RequiredArgsConstructor
class NotificationSettingsController {

	static final String SAME_START_AND_END_DETAIL = "방해 금지 시간의 시작과 끝은 달라야 해요.";

	private final NotificationSettingsService service;

	/** 내 설정. 저장한 적이 없으면 둘 다 {@code null}(꺼짐)이다. */
	@GetMapping("/api/me/notification-settings")
	NotificationSettingsResponse mySettings(@AuthenticationPrincipal LoginUser loginUser) {
		return NotificationSettingsResponse.from(this.service.mine(loginUser.userId()));
	}

	/** 내 설정 전체를 바꾼다. 빠졌거나 {@code null}인 항목은 끈다. */
	@PutMapping("/api/me/notification-settings")
	NotificationSettingsResponse changeMySettings(@AuthenticationPrincipal LoginUser loginUser,
			@Valid @RequestBody NotificationSettingsRequest request) {
		return NotificationSettingsResponse.from(this.service.change(loginUser.userId(), request.toSettings()));
	}

	/**
	 * @param secondReminderMinutes 두 번째 알림을 마감 몇 분 전에 보낼지. 끄려면 {@code null}
	 * @param quietHours 방해 금지 시간. 끄려면 {@code null}
	 */
	record NotificationSettingsRequest(
			@Nullable @Min(PersonalSettings.MIN_MINUTES) @Max(PersonalSettings.MAX_MINUTES) Integer secondReminderMinutes,
			@Nullable @Valid QuietHoursRequest quietHours) {

		PersonalSettings toSettings() {
			return new PersonalSettings(this.secondReminderMinutes,
					this.quietHours == null ? null : this.quietHours.toQuietHours());
		}

	}

	/**
	 * @param start 시작 시각 ({@code "HH:mm"}, 포함)
	 * @param end 끝나는 시각 ({@code "HH:mm"}, 빼고). 시작보다 이르면 다음 날이다
	 */
	record QuietHoursRequest(@NotNull @JsonFormat(pattern = "HH:mm") LocalTime start,
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime end) {

		QuietHours toQuietHours() {
			if (this.start.equals(this.end)) {
				throw new BadRequestException(SAME_START_AND_END_DETAIL);
			}
			return new QuietHours(this.start, this.end);
		}

	}

	/**
	 * @param secondReminderMinutes 두 번째 알림을 마감 몇 분 전에 보낼지. 꺼져 있으면 {@code null}
	 * @param quietHours 방해 금지 시간. 꺼져 있으면 {@code null}
	 */
	record NotificationSettingsResponse(@Nullable Integer secondReminderMinutes,
			@Nullable QuietHoursResponse quietHours) {

		static NotificationSettingsResponse from(PersonalSettings settings) {
			QuietHours quietHours = settings.quietHours();
			return new NotificationSettingsResponse(settings.secondReminderMinutes(),
					quietHours == null ? null : new QuietHoursResponse(quietHours.start(), quietHours.end()));
		}

	}

	/**
	 * @param start 시작 시각 ({@code "HH:mm"}, 포함)
	 * @param end 끝나는 시각 ({@code "HH:mm"}, 빼고). 시작보다 이르면 다음 날이다
	 */
	record QuietHoursResponse(@JsonFormat(pattern = "HH:mm") LocalTime start,
			@JsonFormat(pattern = "HH:mm") LocalTime end) {
	}

}
