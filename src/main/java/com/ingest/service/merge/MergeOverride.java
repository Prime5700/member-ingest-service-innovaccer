package com.ingest.service.merge;

/** A reviewer's correction: force two source records together (MERGE) or apart (SPLIT). */
public record MergeOverride(Action action, SourceKey a, SourceKey b) {

	public enum Action {

		MERGE, SPLIT

	}

}
