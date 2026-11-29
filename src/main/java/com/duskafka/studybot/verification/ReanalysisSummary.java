package com.duskafka.studybot.verification;

public record ReanalysisSummary(int parserVersion, int examined, int identified, int unchanged, int skipped,
		int remaining) {
}
