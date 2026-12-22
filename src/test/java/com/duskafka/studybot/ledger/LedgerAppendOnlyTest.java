package com.duskafka.studybot.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

/**
 * 앱 코드에 원장 줄을 고치거나 지우는 경로가 없다 (S20 수용 기준, R10, 5.11 '원장은 추가만 해요'). 예외는 하나, 계정 삭제가 당사자 줄의 메모만
 * 지우는 것이다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기"). DB 권한으로도 막는 것은 {@code DeployDbRolesIntegrationTest}가
 * 본다.
 */
class LedgerAppendOnlyTest {

	/** 원장 테이블이나 엔티티를 고치거나 지우거나 비우는 SQL·JPQL. */
	private static final Pattern MUTATION = Pattern.compile(
			"(update\\s+(only\\s+)?|delete\\s+(from\\s+)?(only\\s+)?|truncate\\s+(table\\s+)?|merge\\s+into\\s+)"
					+ "(studybot\\.penalty_ledger|penalty_ledger|LedgerEntry)\\b",
			Pattern.CASE_INSENSITIVE);

	/** 하나뿐인 예외: 계정 삭제가 메모 열만 바꾼다. 다른 열을 더하면 이 테스트가 깨진다. */
	private static final Pattern MEMO_ERASURE = Pattern.compile("""
			update studybot\\.penalty_ledger
			set memo = case when amount < 0 then :erased end
			where user_id = :userId and memo is not null""".replaceAll("\\s+", "\\\\s+"));

	private static final JavaClasses LEDGER = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("com.duskafka.studybot.ledger");

	@Test
	@DisplayName("S20: 원장 저장소는 추가와 조회만 있다 (JpaRepository·CrudRepository를 상속하지 않고, 쓰기 쿼리는 insert와 계정 삭제의 메모 지우기뿐)")
	void repositoriesOnlyInsertAndRead() {
		List<JavaClass> repositories = LEDGER.stream().filter(type -> type.isAssignableTo(Repository.class)).toList();
		assertThat(repositories).isNotEmpty();
		assertThat(repositories).noneMatch(type -> type.isAssignableTo(CrudRepository.class));
		assertThat(repositories).flatExtracting(JavaClass::getMethods).allSatisfy(method -> {
			assertThat(method.getName()).doesNotContainPattern("(?i)^(delete|remove|save|update|merge)");
			if (method.isAnnotatedWith(Modifying.class)) {
				String query = method.getAnnotationOfType(Query.class).value().strip();
				if (!MEMO_ERASURE.matcher(query).matches()) {
					assertThat(query).startsWithIgnoringCase("insert into ");
				}
			}
		});
	}

	@Test
	@DisplayName("S20: 원장 엔티티는 바꿀 수 없다 (@Immutable, setter 없음)")
	void entitiesAreImmutable() {
		List<JavaClass> entities = LEDGER.stream().filter(type -> type.isAnnotatedWith(Entity.class)).toList();
		assertThat(entities).isNotEmpty().allMatch(type -> type.isAnnotatedWith(Immutable.class));
		assertThat(entities).flatExtracting(JavaClass::getMethods)
			.filteredOn(method -> method.getModifiers().contains(JavaModifier.PUBLIC))
			.noneMatch(method -> method.getName().startsWith("set"));
	}

	@Test
	@DisplayName("S20: 앱 코드 어디에도 원장을 고치거나 지우는 쿼리가 없다 (계정 삭제의 메모 지우기 하나만 빼고)")
	void noQueryMutatesTheLedger() {
		assertThat("update studybot.penalty_ledger set amount = 0").containsPattern(MUTATION);
		assertThat("delete from LedgerEntry e").containsPattern(MUTATION);
		assertThat("update studybot.penalty_ledger set memo = null, amount = 0").doesNotContainPattern(MEMO_ERASURE);
		try (Stream<Path> files = Files.walk(Path.of("src", "main", "java"))) {
			List<Path> sources = files.filter(path -> path.toString().endsWith(".java")).toList();
			assertThat(sources).filteredOn(path -> MEMO_ERASURE.matcher(read(path)).find())
				.as("메모를 지우는 곳")
				.extracting(path -> path.getFileName().toString())
				.containsExactly("LedgerEntryRepository.java");
			assertThat(sources).allSatisfy(path -> assertThat(MEMO_ERASURE.matcher(read(path)).replaceFirst(""))
				.as(path.toString())
				.doesNotContainPattern(MUTATION));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static String read(Path path) {
		try {
			return Files.readString(path);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
