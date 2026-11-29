package com.duskafka.studybot.verification;

import org.springframework.stereotype.Service;

@Service
public class PendingSolveReanalysis {

	public ReanalysisSummary reanalyze(int parserVersionBelow) {
		return reanalyze(parserVersionBelow, ProblemParser.VERSION);
	}

	ReanalysisSummary reanalyze(int parserVersionBelow, int currentVersion) {
		throw new UnsupportedOperationException("S15 구현 전");
	}

}
