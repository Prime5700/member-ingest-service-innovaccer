package com.ingest.service.outreach;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.ingest.service.member.GoldenRow;
import com.ingest.service.member.MemberRepository;
import com.ingest.service.member.MemberService;
import com.ingest.service.merge.MatchKeys;

@Service
public class OutreachService {

	private final MemberRepository repository;

	private final PriorityRanker ranker;

	private final LocalDate asOfDate;

	public OutreachService(MemberRepository repository, PriorityRanker ranker,
			@Value("${app.as-of-date}") String asOfDate) {
		this.repository = repository;
		this.ranker = ranker;
		this.asOfDate = LocalDate.parse(asOfDate);
	}

	public PriorityList priority(UUID tenantId, PriorityList.Request request) {
		String careManager = request == null ? null : MatchKeys.careManager(request.careManager());
		int limit = MemberService.limit(request == null ? null : request.limit());

		Map<UUID, GoldenRow> rows = new HashMap<>();
		List<PriorityRanker.Candidate> candidates = new ArrayList<>();
		for (GoldenRow r : repository.priorityCandidates(tenantId, careManager)) {
			rows.put(r.goldenId(), r);
			candidates.add(new PriorityRanker.Candidate(r.goldenId(), r.contactable(), r.riskTier(),
					r.openGaps().size(), r.lastContactAt()));
		}
		List<PriorityRanker.Candidate> ranked = ranker.rank(candidates);

		List<PriorityList.Item> items = new ArrayList<>();
		for (int i = 0; i < Math.min(limit, ranked.size()); i++) {
			GoldenRow r = rows.get(ranked.get(i).goldenId());
			items.add(new PriorityList.Item(i + 1, r.goldenId(), r.displayName(), r.preferredLanguage(), r.riskTier(),
					r.openGaps(), r.careManager(), r.lastContact(), r.outreachConsent(), r.deceasedDate() != null,
					r.contactable(), r.contactBlockReason(), r.flags()));
		}
		return new PriorityList(asOfDate, ranked.size(), List.copyOf(items));
	}

}
