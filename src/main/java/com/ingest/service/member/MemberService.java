package com.ingest.service.member;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.ingest.service.error.ApiProblemException;
import com.ingest.service.merge.MatchKeys;

/**
 * Lookup, fetch and search. Every error has fixed text: an unknown mbr_id or golden_id is
 * never echoed back. Another tenant's record is simply "not found" (404).
 */
@Service
public class MemberService {

	public static final int DEFAULT_LIMIT = 50;

	public static final int MAX_LIMIT = 200;

	private final MemberRepository repository;

	public MemberService(MemberRepository repository) {
		this.repository = repository;
	}

	public MemberView lookup(UUID tenantId, MemberRequests.Lookup request) {
		if (request == null || request.mbrId() == null || request.mbrId().isBlank()) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "missing_mbr_id", "Body field 'mbr_id' is required.");
		}
		String source = request.source() == null || request.source().isBlank() ? null : request.source().trim();
		List<UUID> ids = repository.goldenIdsForMbrId(tenantId, request.mbrId().trim(), source);
		if (ids.isEmpty()) {
			throw notFound();
		}
		if (ids.size() > 1) {
			throw new ApiProblemException(HttpStatus.CONFLICT, "ambiguous_mbr_id",
					"This mbr_id belongs to more than one member. Send 'source' as well.");
		}
		return get(tenantId, ids.get(0));
	}

	/** golden_id arrives as text so a malformed id is a plain 404, like an unknown one. */
	public MemberView get(UUID tenantId, String goldenId) {
		UUID id;
		try {
			id = UUID.fromString(goldenId);
		}
		catch (IllegalArgumentException ex) {
			throw notFound();
		}
		return get(tenantId, id);
	}

	private MemberView get(UUID tenantId, UUID goldenId) {
		GoldenRow row = repository.findById(tenantId, goldenId).orElseThrow(MemberService::notFound);
		return row.toView(repository.sourceIds(tenantId, List.of(goldenId)).getOrDefault(goldenId, List.of()));
	}

	/** Exact care manager match ignoring case and accents; keyset pages in golden_id order. */
	public MemberRequests.SearchPage search(UUID tenantId, MemberRequests.Search request) {
		String key = request == null ? null : MatchKeys.careManager(request.careManager());
		if (key == null) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "missing_care_manager",
					"Body field 'care_manager' is required.");
		}
		int limit = limit(request.limit());
		UUID after = request.cursor() == null || request.cursor().isBlank() ? null : decodeCursor(request.cursor());
		List<GoldenRow> rows = repository.searchByCareManager(tenantId, key, after, limit + 1);
		boolean more = rows.size() > limit;
		List<GoldenRow> page = more ? rows.subList(0, limit) : rows;
		var sourceIds = repository.sourceIds(tenantId, page.stream().map(GoldenRow::goldenId).toList());
		List<MemberView> items = page.stream()
			.map(r -> r.toView(sourceIds.getOrDefault(r.goldenId(), List.of())))
			.toList();
		String next = more ? encodeCursor(page.get(page.size() - 1).goldenId()) : null;
		return new MemberRequests.SearchPage(items, next);
	}

	public static int limit(Integer requested) {
		if (requested == null) {
			return DEFAULT_LIMIT;
		}
		if (requested < 1 || requested > MAX_LIMIT) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "invalid_limit",
					"'limit' must be between 1 and " + MAX_LIMIT + ".");
		}
		return requested;
	}

	static String encodeCursor(UUID after) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(after.toString().getBytes(StandardCharsets.UTF_8));
	}

	static UUID decodeCursor(String cursor) {
		try {
			return UUID.fromString(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
		}
		catch (IllegalArgumentException ex) {
			throw new ApiProblemException(HttpStatus.BAD_REQUEST, "invalid_cursor", "'cursor' is not valid.");
		}
	}

	private static ApiProblemException notFound() {
		return new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No member matches.");
	}

}
