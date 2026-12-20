package com.ingest.service.merge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Groups source records into people. Plain Java: no Spring, no SQL.
 * <p>
 * Auto-merge needs the same normalised last name, birth year and phone (the block) AND a
 * first name that is equal or a known nickname equivalent. Phone + birth year alone never
 * merges. Same block with an unrelated first name is not merged; it is reported for review.
 * <p>
 * Reviewer overrides: MERGE links two records whatever their fields; SPLIT keeps two
 * records in different groups even if they would auto-merge. Links are applied in a fixed
 * order (merges, then auto links, each sorted by key), so the result never depends on
 * input order.
 */
public final class Matcher {

	/** The matching view of one source record (its current version). */
	public record Candidate(SourceKey key, String firstNameKey, String canonicalFirstName, String blockKey) {

		public static Candidate of(SourceKey key, MemberData data) {
			String first = MatchKeys.name(data.firstName());
			return new Candidate(key, first, Nicknames.canonical(first), MatchKeys.blockKey(data));
		}

	}

	/** One person. Members are sorted; the first is the anchor that names the golden_id. */
	public record Cluster(List<SourceKey> members, MatchReason reason) {

		public SourceKey anchor() {
			return members.get(0);
		}

	}

	/** Two records in the same block with unrelated first names: left apart, needs a human. */
	public record ReviewPair(SourceKey a, SourceKey b) {
	}

	public record Result(List<Cluster> clusters, List<ReviewPair> reviews) {
	}

	private Matcher() {
	}

	public static Result match(Collection<Candidate> input, Collection<MergeOverride> overrides) {
		// Sorted, de-duplicated by key: index order is the deterministic order for everything.
		Map<SourceKey, Candidate> byKey = new TreeMap<>();
		for (Candidate c : input) {
			byKey.put(c.key(), c);
		}
		List<Candidate> nodes = new ArrayList<>(byKey.values());
		Map<SourceKey, Integer> index = new HashMap<>();
		for (int i = 0; i < nodes.size(); i++) {
			index.put(nodes.get(i).key(), i);
		}

		UnionFind uf = new UnionFind(nodes.size());
		List<int[]> splits = new ArrayList<>();
		List<int[]> forcedMerges = new ArrayList<>();
		for (MergeOverride o : overrides) {
			Integer a = index.get(o.a());
			Integer b = index.get(o.b());
			if (a == null || b == null || a.equals(b)) {
				continue; // the other record is not loaded (or does not exist yet)
			}
			int[] pair = { Math.min(a, b), Math.max(a, b) };
			(o.action() == MergeOverride.Action.SPLIT ? splits : forcedMerges).add(pair);
		}
		forcedMerges.sort((x, y) -> x[0] != y[0] ? Integer.compare(x[0], y[0]) : Integer.compare(x[1], y[1]));
		for (int[] e : forcedMerges) {
			uf.union(e[0], e[1], splits, true);
		}

		// Auto links: all pairs inside a block with the same canonical first name.
		Map<String, List<Integer>> blocks = new LinkedHashMap<>();
		for (int i = 0; i < nodes.size(); i++) {
			blocks.computeIfAbsent(nodes.get(i).blockKey(), k -> new ArrayList<>()).add(i);
		}
		List<ReviewPair> reviews = new ArrayList<>();
		for (List<Integer> block : blocks.values()) {
			for (int x = 0; x < block.size(); x++) {
				for (int y = x + 1; y < block.size(); y++) {
					int a = block.get(x);
					int b = block.get(y);
					if (nodes.get(a).canonicalFirstName().equals(nodes.get(b).canonicalFirstName())) {
						uf.union(a, b, splits, false);
					}
				}
			}
		}
		// Review pairs are decided after all links, so they only name records left apart.
		for (List<Integer> block : blocks.values()) {
			for (int x = 0; x < block.size(); x++) {
				for (int y = x + 1; y < block.size(); y++) {
					int a = block.get(x);
					int b = block.get(y);
					boolean unrelated = !nodes.get(a).canonicalFirstName().equals(nodes.get(b).canonicalFirstName());
					if (unrelated && uf.find(a) != uf.find(b)) {
						reviews.add(new ReviewPair(nodes.get(a).key(), nodes.get(b).key()));
					}
				}
			}
		}

		Map<Integer, List<Integer>> groups = new TreeMap<>();
		for (int i = 0; i < nodes.size(); i++) {
			groups.computeIfAbsent(uf.find(i), k -> new ArrayList<>()).add(i);
		}
		List<Cluster> clusters = new ArrayList<>();
		for (Map.Entry<Integer, List<Integer>> g : groups.entrySet()) {
			List<SourceKey> members = new ArrayList<>();
			Set<String> firstNames = new HashSet<>();
			for (int i : g.getValue()) {
				members.add(nodes.get(i).key());
				firstNames.add(nodes.get(i).firstNameKey());
			}
			MatchReason reason;
			if (members.size() == 1) {
				reason = MatchReason.SINGLE;
			}
			else if (uf.usedOverride(g.getKey())) {
				reason = MatchReason.OVERRIDE;
			}
			else {
				reason = firstNames.size() == 1 ? MatchReason.EXACT : MatchReason.NICKNAME;
			}
			clusters.add(new Cluster(List.copyOf(members), reason));
		}
		return new Result(List.copyOf(clusters), List.copyOf(reviews));
	}

	/** Union-find whose root is always the lowest index, with cannot-link (split) checks. */
	private static final class UnionFind {

		private final int[] parent;

		private final boolean[] override;

		UnionFind(int n) {
			parent = new int[n];
			override = new boolean[n];
			for (int i = 0; i < n; i++) {
				parent[i] = i;
			}
		}

		int find(int i) {
			while (parent[i] != i) {
				parent[i] = parent[parent[i]];
				i = parent[i];
			}
			return i;
		}

		boolean usedOverride(int root) {
			return override[root];
		}

		void union(int a, int b, List<int[]> splits, boolean fromOverride) {
			int ra = find(a);
			int rb = find(b);
			if (ra == rb) {
				return;
			}
			for (int[] s : splits) {
				int sx = find(s[0]);
				int sy = find(s[1]);
				if ((sx == ra && sy == rb) || (sx == rb && sy == ra)) {
					return; // a reviewer said these two people are different
				}
			}
			int root = Math.min(ra, rb);
			int child = Math.max(ra, rb);
			parent[child] = root;
			override[root] = override[root] || override[child] || fromOverride;
		}

	}

}
