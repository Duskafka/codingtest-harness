package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.InboxIntake.Receipt;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.discord.command.CommandReply.Text;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 상태를 바꾸는 명령({@code /면제}, {@code /연결})을 한 번만, 3초 안에 처리한다 (S30, 5.15, 결정 제안서 023 2번).
 *
 * <ul>
 * <li><b>한 번만:</b> 수신함에 이 상호작용을 '처리함'으로 남기는 것과 명령이 하는 일을 한 트랜잭션에서 한다. 둘은 함께 커밋되거나 함께 되돌아간다. 같은
 * 상호작용이 또 오면 바꾸는 것 없이 이미 처리했다고 답한다. 거절(예외)이면 기록도 되돌아가서, 같은 요청이 또 와도 다시 거절될 뿐이다.</li>
 * <li><b>3초 안에:</b> 트랜잭션에 {@value #TIMEOUT_SECONDS}초 제한을 건다. 다른 작업이 잠금을 오래 잡고 있으면 되돌리고 다시 시도하라고 답한다. 답이 간 뒤에
 * 몰래 면제권을 쓰는 일이 없다.</li>
 * </ul>
 *
 * 수신함에는 명령 이름만 남긴다. 디스코드 사용자 ID, 칸에 넣은 값(연결 코드), 명령 토큰은 남기지 않는다 (9.8).
 */
@Component
class InteractionTransactions {

	/** 첫 응답 한도 3초에서 서명 확인, 롤백, 네트워크에 쓸 시간을 뺀 것. */
	private static final int TIMEOUT_SECONDS = 2;

	/** 수신함의 이벤트 이름. */
	private static final String EVENT_TYPE = "discord-command";

	static final Text ALREADY_HANDLED = new Text("이미 처리한 명령이에요. 지금 상태는 /현황에서 볼 수 있어요.");

	private final InboxIntake inbox;

	private final JsonMapper jsonMapper;

	private final EntityManager entityManager;

	private final TransactionTemplate transaction;

	InteractionTransactions(InboxIntake inbox, JsonMapper jsonMapper, EntityManager entityManager,
			PlatformTransactionManager transactionManager) {
		this.inbox = inbox;
		this.jsonMapper = jsonMapper;
		this.entityManager = entityManager;
		this.transaction = new TransactionTemplate(transactionManager);
		this.transaction.setTimeout(TIMEOUT_SECONDS);
	}

	/**
	 * @param work 명령이 하는 일. 거절은 예외로 던진다
	 * @return 명령의 답. 이미 처리한 상호작용이면 {@link #ALREADY_HANDLED}
	 */
	CommandReply once(SlashCommand command, Supplier<CommandReply> work) {
		return Objects.requireNonNull(this.transaction.execute(status -> {
			// open-in-view라 요청 하나가 영속성 컨텍스트를 함께 쓴다. 스터디를 고르며 읽은 규칙·멤버십의 옛 값이 잠근 뒤의 조회에 나오지 않게 비운다
			this.entityManager.clear();
			Receipt receipt = this.inbox.recordHandled(WebhookSource.DISCORD, command.interactionId(), EVENT_TYPE,
					this.jsonMapper.writeValueAsString(Map.of("command", command.name())));
			return receipt == Receipt.DUPLICATE ? ALREADY_HANDLED : work.get();
		}));
	}

}
