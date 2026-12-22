package com.duskafka.studybot.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.persistence.SettlementStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 정산 스냅샷은 만든 시점의 값이라 고치거나 지우지 않는다 (5.11 '이후 정정은 다음 정산에 나온다', S21). 원장({@link LedgerAppendOnlyTest})과 달리 DB
 * 권한은 회수하지 않아서(infra 9.4는 원장만 말한다, S21 PR 판단 기록) 코드에 길이 없는지를 여기서 지킨다.
 */
class SettlementAppendOnlyTest {

	private static final Pattern MUTATION = Pattern.compile(
			"(update|delete\\s+from|truncate(\\s+table)?|merge\\s+into)\\s+(studybot\\.)?settlements\\b",
			Pattern.CASE_INSENSITIVE);

	@Test
	@DisplayName("S21: 저장소에는 추가와 조회만 있다")
	void storeOnlyInsertsAndReads() {
		List<String> methods = Arrays.stream(SettlementStore.class.getDeclaredMethods())
			.filter(method -> Modifier.isPublic(method.getModifiers()) && !method.isSynthetic())
			.map(Method::getName)
			.distinct()
			.toList();

		assertThat(methods).containsExactlyInAnyOrder("insertIfAbsent", "find", "latest", "page", "count");
	}

	@Test
	@DisplayName("S21: 앱 코드와 마이그레이션에 settlements를 고치거나 지우는 SQL이 없다")
	void noSqlMutatesSettlements() {
		assertThat(MUTATION.matcher("UPDATE studybot.settlements SET").find()).as("패턴이 실제로 찾는지").isTrue();
		assertThat(MUTATION.matcher("delete from settlements").find()).isTrue();

		try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
			assertThat(files.filter(file -> file.toString().endsWith(".java") || file.toString().endsWith(".sql"))
				.filter(file -> MUTATION.matcher(read(file)).find())).isEmpty();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
