package com.ingest.service.merge;

import static com.ingest.service.merge.M.m;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class MatcherTest {

	private static Matcher.Candidate c(M m) {
		return Matcher.Candidate.of(new SourceKey("export", m.mbrId), m.data());
	}

	private static SourceKey k(String mbrId) {
		return new SourceKey("export", mbrId);
	}

	@Test
	void nicknamePairMergesWithReasonNickname() {
		var r = Matcher.match(List.of(c(m("SYN-T-2").first("Bill")), c(m("SYN-T-1").first("William"))), List.of());
		assertThat(r.clusters()).hasSize(1);
		assertThat(r.clusters().get(0).members()).containsExactly(k("SYN-T-1"), k("SYN-T-2"));
		assertThat(r.clusters().get(0).reason()).isEqualTo(MatchReason.NICKNAME);
		assertThat(r.reviews()).isEmpty();
	}

	@Test
	void identicalNamesMergeWithReasonExactIgnoringCaseAndAccents() {
		var r = Matcher.match(List.of(c(m("SYN-T-1").first("José").last("Núñez")),
				c(m("SYN-T-2").first("jose").last("NUNEZ"))), List.of());
		assertThat(r.clusters()).singleElement().extracting(Matcher.Cluster::reason).isEqualTo(MatchReason.EXACT);
	}

	@Test
	void sameNameWithDifferentBirthYearDoesNotMerge() {
		var r = Matcher.match(List.of(c(m("SYN-T-1").first("Hiroshi").last("Saldana").birth(1965)),
				c(m("SYN-T-2").first("Hiroshi").last("Saldana").birth(1977))), List.of());
		assertThat(r.clusters()).hasSize(2).allMatch(cl -> cl.reason() == MatchReason.SINGLE);
	}

	@Test
	void sharedPhoneAndBirthYearAloneNeverMerge() {
		var r = Matcher.match(List.of(c(m("SYN-T-1").first("Ana").last("Lopez")),
				c(m("SYN-T-2").first("Ana").last("Cordova"))), List.of());
		assertThat(r.clusters()).hasSize(2);
		assertThat(r.reviews()).isEmpty();
	}

	@Test
	void sameBlockWithUnrelatedFirstNamesIsFlaggedForReviewNotMerged() {
		var r = Matcher.match(List.of(c(m("SYN-T-1").first("Ana")), c(m("SYN-T-2").first("Rosa"))), List.of());
		assertThat(r.clusters()).hasSize(2);
		assertThat(r.reviews()).containsExactly(new Matcher.ReviewPair(k("SYN-T-1"), k("SYN-T-2")));
	}

	@Test
	void splitOverrideKeepsAnAutoMatchApart() {
		var split = new MergeOverride(MergeOverride.Action.SPLIT, k("SYN-T-1"), k("SYN-T-2"));
		var r = Matcher.match(List.of(c(m("SYN-T-1")), c(m("SYN-T-2"))), List.of(split));
		assertThat(r.clusters()).hasSize(2);
	}

	@Test
	void splitHoldsEvenWhenAThirdRecordWouldBridgeThem() {
		var split = new MergeOverride(MergeOverride.Action.SPLIT, k("SYN-T-1"), k("SYN-T-3"));
		var r = Matcher.match(List.of(c(m("SYN-T-1")), c(m("SYN-T-2")), c(m("SYN-T-3"))), List.of(split));
		assertThat(r.clusters()).hasSize(2);
		assertThat(r.clusters()).noneMatch(cl -> cl.members().containsAll(List.of(k("SYN-T-1"), k("SYN-T-3"))));
	}

	@Test
	void mergeOverrideJoinsRecordsInDifferentBlocks() {
		var merge = new MergeOverride(MergeOverride.Action.MERGE, k("SYN-T-1"), k("SYN-T-2"));
		var r = Matcher.match(List.of(c(m("SYN-T-1").phone("(404) 555-0100")),
				c(m("SYN-T-2").phone("(404) 555-0199"))), List.of(merge));
		assertThat(r.clusters()).singleElement().extracting(Matcher.Cluster::reason).isEqualTo(MatchReason.OVERRIDE);
	}

	@Test
	void resultDoesNotDependOnInputOrder() {
		List<Matcher.Candidate> input = new ArrayList<>(List.of(c(m("SYN-T-5").first("Bill")),
				c(m("SYN-T-3").first("William")), c(m("SYN-T-4").first("Rosa")), c(m("SYN-T-1").first("Will")),
				c(m("SYN-T-2").first("Ana").last("Other"))));
		var split = List.of(new MergeOverride(MergeOverride.Action.SPLIT, k("SYN-T-3"), k("SYN-T-5")));
		var expected = Matcher.match(input, split);
		Random random = new Random(7);
		for (int i = 0; i < 20; i++) {
			Collections.shuffle(input, random);
			assertThat(Matcher.match(input, split)).isEqualTo(expected);
		}
	}

}
