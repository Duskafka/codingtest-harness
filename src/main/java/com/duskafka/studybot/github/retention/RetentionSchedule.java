package com.duskafka.studybot.github.retention;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 보관 기간 정리의 스케줄 진입점 (S15 만들 것 4·6, R16, security.md 9.8). 웹훅 원본 14일, 삭제된 설치의 계정 값 30일.
 *
 * <ul>
 * <li>주기는 {@code studybot.github.retention.cron}(기본 매시 41분)이다. 보관 기간이 날 단위라 한 시간 늦어도 괜찮고, 정각에 몰리는 다른
 * 작업과 겹치지 않게 41분에 둔다. 테스트는 {@code "-"}로 끄고 정리 작업을 직접 부른다.</li>
 * <li>서버가 여러 대여도 한 번만 돈다 (ShedLock). 두 정리는 멱등이라 두 번 돌아도 결과는 같다. 한쪽이 실패해도 다른 쪽은 한다.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RetentionSchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "github-retention";

	private final WebhookPayloadRetention payloadRetention;

	private final InstallationAccountRetention installationRetention;

	@Scheduled(cron = "${studybot.github.retention.cron:0 41 * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		try {
			int purged = this.payloadRetention.purgeExpired();
			if (purged > 0) {
				log.info("받은 지 14일이 지난 웹훅 원본을 비웠어요: {}행", purged);
			}
		}
		catch (RuntimeException ex) {
			log.error("웹훅 원본을 비우지 못했어요. 다음 실행에서 다시 해요", ex);
		}
		try {
			int cleared = this.installationRetention.clearExpired();
			if (cleared > 0) {
				log.info("삭제된 지 30일이 지난 GitHub App 설치의 계정 값을 비웠어요: {}행", cleared);
			}
		}
		catch (RuntimeException ex) {
			log.error("삭제된 설치의 계정 값을 비우지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
