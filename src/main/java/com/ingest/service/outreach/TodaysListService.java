package com.ingest.service.outreach;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ingest.service.member.GoldenRow;
import com.ingest.service.member.MemberRepository;
import com.ingest.service.merge.MatchKeys;

/**
 * Computed at read time from golden records; nothing is stored. Eligibility is the same
 * query as the priority list: contactable, with at least one open gap.
 */
@Service
public class TodaysListService {

	static final int PER_CARE_MANAGER = 20;

	private static final String NO_CARE_MANAGER = "\uffff"; // sorts last

	private record Scored(GoldenRow row, int measureYear, long days, BigDecimal base, BigDecimal score) {
	}

	private final MemberRepository repository;

	private final PriorityScore priorityScore;

	private final DeadlineBoost boost;

	private final Clock clock;

	public TodaysListService(MemberRepository repository, PriorityScore priorityScore, DeadlineBoost boost,
			Clock runClock) {
		this.repository = repository;
		this.priorityScore = priorityScore;
		this.boost = boost;
		this.clock = runClock;
	}

	public TodaysList todays(UUID tenantId, String careManager) {
		LocalDate runDate = LocalDate.now(clock);
		List<GoldenRow> rows = repository.priorityCandidates(tenantId, MatchKeys.careManager(careManager));
		// Gaps are open "as of snapshot_date", so they belong to that snapshot's year.
		Map<UUID, LocalDate> snapshots = repository.newestSnapshots(tenantId,
				rows.stream().map(GoldenRow::goldenId).toList());

		Map<String, List<Scored>> groups = new TreeMap<>();
		for (GoldenRow r : rows) {
			int year = snapshots.get(r.goldenId()).getYear();
			long days = DeadlineBoost.daysToMeasureYearEnd(runDate, year);
			BigDecimal base = priorityScore.of(new PriorityRanker.Candidate(r.goldenId(), r.contactable(),
					r.riskTier(), r.openGaps().size(), r.lastContactAt()));
			String key = MatchKeys.careManager(r.careManager());
			groups.computeIfAbsent(key == null ? NO_CARE_MANAGER : key, k -> new ArrayList<>())
				.add(new Scored(r, year, days, base, boost.apply(base, days)));
		}

		List<TodaysList.Group> out = new ArrayList<>();
		for (List<Scored> group : groups.values()) {
			group.sort(Comparator.comparing(Scored::score).reversed()
				.thenComparing(s -> s.row().goldenId().toString()));
			List<TodaysList.Member> members = new ArrayList<>();
			for (Scored s : group.subList(0, Math.min(PER_CARE_MANAGER, group.size()))) {
				GoldenRow r = s.row();
				members.add(new TodaysList.Member(members.size() + 1, r.goldenId(), r.displayName(),
						r.preferredLanguage(), r.riskTier(), r.openGaps(), r.lastContact(), r.outreachConsent(),
						r.deceasedDate() != null, r.contactable(), r.contactBlockReason(), r.flags(), s.measureYear(),
						s.days(), s.base(), boost.appliesAt(s.days()), s.score()));
			}
			out.add(new TodaysList.Group(group.get(0).row().careManager(), group.size(), members));
		}
		return new TodaysList(runDate, boost.enabled(), boost.multiplier(), boost.windowDays(), out);
	}

}
