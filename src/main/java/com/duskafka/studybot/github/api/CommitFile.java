package com.duskafka.studybot.github.api;

import org.jspecify.annotations.Nullable;

/**
 * 커밋 하나가 바꾼 파일 ({@code GET /repos/{owner}/{repo}/commits/{ref}}의 {@code files[]}, S19).
 *
 * @param filename 파일 경로 (이름을 바꿨으면 새 경로)
 * @param status {@code added}, {@code removed}, {@code modified}, {@code renamed}, {@code copied}, {@code changed},
 * {@code unchanged} 중 하나
 * @param previousFilename 이름을 바꾸기 전 경로 ({@code renamed}일 때)
 */
public record CommitFile(String filename, String status, @Nullable String previousFilename) {
}
