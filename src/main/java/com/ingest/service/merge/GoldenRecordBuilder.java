package com.ingest.service.merge;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

import com.ingest.service.merge.GoldenRecord.Conflict;
import com.ingest.service.merge.GoldenRecord.Flag;
import com.ingest.service.merge.GoldenRecord.Gap;

/**
 * Builds golden records from scratch out of stored source versions and claims. Plain
 * Java: no Spring, no SQL. The output depends only on the set of inputs, never on their
 * order, so replays and shuffled loads give identical records.
 * <p>
 * Rules (SPEC "Merge rules"):
 * <ol>
 * <li>Per source key, the current version is the one with the newest snapshot_date; ties go
 * to the newest valid last_contact_at, then the lowest content hash.</li>
 * <li>Across a person's keys, the newest valid last_contact_at wins; nulls lose; ties go to
 * the lowest mbr_id. Disagreeing served fields are recorded as conflicts.</li>
 * <li>Revoked consent or a deceased_date on ANY version, older ones included, always wins.</li>
 * <li>Gaps are the union of the current versions' open gaps; a closes_gap claim for the
 * same code closes one. Informational claims never change gaps.</li>
 * <li>Times after the as-of date are kept and flagged, and ignored when choosing winners.</li>
 * </ol>
 */
public final class GoldenRecordBuilder {

	/**
	 * Bump whenever the output of this class changes: rows written by an older version are
	 * rebuilt at startup. 2 = slice 3 (display name, phone, preferred language).
	 */
	public static final int VERSION = 2;

	private final LocalDate asOfDate;

	/** Start of the day after the as-of date, UTC. Instants at or after this are "future". */
	private final Instant futureFrom;

	public GoldenRecordBuilder(LocalDate asOfDate) {
		this.asOfDate = Objects.requireNonNull(asOfDate);
		this.futureFrom = asOfDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	public LocalDate asOfDate() {
		return asOfDate;
	}

	/**
	 * Builds every golden record for a closed set of inputs: all versions of every key that
	 * can group together, their claims, and the overrides that mention them.
	 */
	public List<GoldenRecord> build(UUID tenantId, Collection<SourceVersion> versions, Collection<ClaimData> claims,
			Collection<MergeOverride> overrides) {
		Map<SourceKey, List<SourceVersion>> byKey = new TreeMap<>();
		for (SourceVersion v : versions) {
			byKey.computeIfAbsent(v.key(), k -> new ArrayList<>()).add(v);
		}
		Map<SourceKey, SourceVersion> current = new TreeMap<>();
		byKey.forEach((key, list) -> current.put(key, currentVersion(list)));

		List<Matcher.Candidate> candidates = current.values().stream()
			.map(v -> Matcher.Candidate.of(v.key(), v.data()))
			.toList();
		Matcher.Result matched = Matcher.match(candidates, overrides);

		Map<SourceKey, UUID> goldenIdOf = new HashMap<>();
		Map<String, Set<UUID>> goldenIdsByMbrId = new HashMap<>();
		for (Matcher.Cluster c : matched.clusters()) {
			UUID id = GoldenIds.of(tenantId, c.anchor());
			for (SourceKey k : c.members()) {
				goldenIdOf.put(k, id);
				goldenIdsByMbrId.computeIfAbsent(k.mbrId(), m -> new HashSet<>()).add(id);
			}
		}
		Map<String, List<ClaimData>> claimsByMbrId = new HashMap<>();
		for (ClaimData claim : claims) {
			claimsByMbrId.computeIfAbsent(claim.mbrId(), m -> new ArrayList<>()).add(claim);
		}
		Map<UUID, List<Flag>> reviewFlags = new HashMap<>();
		for (Matcher.ReviewPair p : matched.reviews()) {
			UUID a = goldenIdOf.get(p.a());
			UUID b = goldenIdOf.get(p.b());
			reviewFlags.computeIfAbsent(a, k -> new ArrayList<>()).add(new Flag(Flag.REVIEW_POSSIBLE_DUPLICATE, b));
			reviewFlags.computeIfAbsent(b, k -> new ArrayList<>()).add(new Flag(Flag.REVIEW_POSSIBLE_DUPLICATE, a));
		}

		List<GoldenRecord> result = new ArrayList<>();
		for (Matcher.Cluster cluster : matched.clusters()) {
			UUID goldenId = goldenIdOf.get(cluster.anchor());
			List<SourceVersion> currentVersions = cluster.members().stream().map(current::get).toList();
			List<SourceVersion> allVersions = cluster.members().stream()
				.flatMap(k -> byKey.get(k).stream())
				.toList();
			List<Flag> flags = new ArrayList<>(reviewFlags.getOrDefault(goldenId, List.of()));
			List<ClaimData> applicable = new ArrayList<>();
			for (String mbrId : new TreeSet<>(cluster.members().stream().map(SourceKey::mbrId).toList())) {
				List<ClaimData> forId = claimsByMbrId.getOrDefault(mbrId, List.of());
				if (forId.isEmpty()) {
					continue;
				}
				if (goldenIdsByMbrId.get(mbrId).size() > 1) {
					flags.add(new Flag(Flag.AMBIGUOUS_CLAIM, null));
				}
				else {
					applicable.addAll(forId);
				}
			}
			result.add(buildOne(goldenId, cluster, currentVersions, allVersions, applicable, flags));
		}
		result.sort(Comparator.comparing(GoldenRecord::goldenId));
		return List.copyOf(result);
	}

	private GoldenRecord buildOne(UUID goldenId, Matcher.Cluster cluster, List<SourceVersion> currentVersions,
			List<SourceVersion> allVersions, List<ClaimData> claims, List<Flag> flags) {
		SourceVersion winner = currentVersions.stream().min(winnerOrder()).orElseThrow();
		MemberData w = winner.data();

		if (currentVersions.stream().anyMatch(v -> isFuture(v.data()))) {
			flags.add(new Flag(Flag.FUTURE_LAST_CONTACT_AT, null));
		}

		// Rule 4: do-not-contact on any version, older snapshots included, always wins.
		boolean revoked = allVersions.stream().anyMatch(v -> v.data().consent() == Consent.REVOKED);
		LocalDate deceased = allVersions.stream()
			.map(v -> v.data().deceasedDate())
			.filter(Objects::nonNull)
			.min(Comparator.naturalOrder())
			.orElse(null);
		if (deceased != null && deceased.isAfter(asOfDate)) {
			flags.add(new Flag(Flag.FUTURE_DECEASED_DATE, null));
		}
		Consent consent = revoked ? Consent.REVOKED : w.consent();
		String blockReason = deceased != null ? GoldenRecord.BLOCK_DECEASED
				: revoked ? GoldenRecord.BLOCK_CONSENT_REVOKED : null;

		List<Gap> gaps = gaps(currentVersions, claims, flags);

		List<Conflict> conflicts = new ArrayList<>();
		addConflict(conflicts, "care_manager", currentVersions, MemberData::careManager);
		addConflict(conflicts, "risk_tier", currentVersions, m -> m.riskTier() == null ? null : m.riskTier().toString());
		addConflict(conflicts, "outreach_consent", currentVersions, m -> m.consent().dbValue());

		return new GoldenRecord(goldenId, cluster.members(), cluster.reason(), MatchKeys.firstName(w.firstName()),
				MatchKeys.name(w.lastName()), w.birthYear(), MatchKeys.phone(w.phone()),
				w.firstName() + " " + w.lastName(), w.phone(), w.preferredLanguage(), w.careManager(),
				w.riskTier(), gaps, w.lastContactAt(), w.lastContactOutcome(), consent, deceased, blockReason == null,
				blockReason, sortedFlags(flags), List.copyOf(conflicts));
	}

	private List<Gap> gaps(List<SourceVersion> currentVersions, List<ClaimData> claims, List<Flag> flags) {
		Set<String> open = new TreeSet<>();
		for (SourceVersion v : currentVersions) {
			for (String code : v.data().openGaps()) {
				open.add(code.trim());
			}
		}
		List<Gap> gaps = new ArrayList<>();
		boolean futureClaim = false;
		for (String code : open) {
			LocalDate closedBy = null;
			for (ClaimData claim : claims) {
				if (claim.note() != ClaimData.Note.CLOSES_GAP || !claim.code().equals(code)) {
					continue; // informational claims never affect gaps
				}
				if (claim.serviceDate().isAfter(asOfDate)) {
					futureClaim = true;
					continue;
				}
				if (closedBy == null || claim.serviceDate().isBefore(closedBy)) {
					closedBy = claim.serviceDate();
				}
			}
			gaps.add(closedBy == null ? new Gap(code, Gap.Status.OPEN, null)
					: new Gap(code, Gap.Status.CLOSED, closedBy));
		}
		if (futureClaim) {
			flags.add(new Flag(Flag.FUTURE_CLAIM_IGNORED, null));
		}
		return List.copyOf(gaps);
	}

	/** Version order inside one key: newest snapshot, newest valid contact, lowest hash. */
	SourceVersion currentVersion(List<SourceVersion> versions) {
		Comparator<SourceVersion> order = Comparator.comparing(SourceVersion::snapshotDate,
				Comparator.reverseOrder())
			.thenComparing(v -> validContact(v.data()), Comparator.nullsLast(Comparator.reverseOrder()))
			.thenComparing(SourceVersion::contentHash);
		return versions.stream().min(order).orElseThrow();
	}

	/** Winner across keys: newest valid last_contact_at (nulls and future lose), then lowest key. */
	private Comparator<SourceVersion> winnerOrder() {
		return Comparator
			.comparing((SourceVersion v) -> validContact(v.data()), Comparator.nullsLast(Comparator.reverseOrder()))
			.thenComparing(SourceVersion::key);
	}

	/** last_contact_at as a UTC instant, or null when missing or after the as-of date. */
	Instant validContact(MemberData m) {
		if (m.lastContactAt() == null || isFuture(m)) {
			return null;
		}
		return m.lastContactAt().toInstant();
	}

	private boolean isFuture(MemberData m) {
		return m.lastContactAt() != null && !m.lastContactAt().toInstant().isBefore(futureFrom);
	}

	private static void addConflict(List<Conflict> out, String field, List<SourceVersion> versions,
			Function<MemberData, String> value) {
		Set<String> values = new TreeSet<>();
		for (SourceVersion v : versions) {
			String s = value.apply(v.data());
			if (s != null) {
				values.add(s);
			}
		}
		if (values.size() > 1) {
			out.add(new Conflict(field, List.copyOf(values)));
		}
	}

	private static List<Flag> sortedFlags(List<Flag> flags) {
		Set<Flag> unique = new LinkedHashSet<>(flags);
		List<Flag> sorted = new ArrayList<>(unique);
		sorted.sort(Comparator.comparing(Flag::code)
			.thenComparing(f -> f.otherGoldenId() == null ? "" : f.otherGoldenId().toString()));
		return List.copyOf(sorted);
	}

}
