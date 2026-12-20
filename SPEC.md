# Member ingest-and-merge service: build spec

Backend service that ingests member exports and claims for a fictional Medicare
Advantage plan, merges them into golden records (one per real person), and
serves them to a care-gap outreach agent. All data is synthetic.

Time budget: 140 minutes. Core first, stretch only if the core is done.

Labels used below: [BRIEF] required by the brief, [STAKEHOLDER] stated by
Rachel (data platform lead), [DESIGN] our own choice and open to change.

## Stack [DESIGN]
- Java, Spring Boot, Maven. Web, Security, JDBC, Validation, Flyway, PostgreSQL driver.
- `JdbcClient` with plain SQL. No JPA.
- Neon Postgres. Pooled URL for the app, direct URL for Flyway, `sslmode=require`.
- Neon sleeps when idle: allow about 30 s for connections.
- All secrets and URLs come from environment variables. Never commit them.

## Input files
Put them in `data/`: `members_page_1.json` to `members_page_5.json`,
`recent_claims.json`, `metadata.json`.

Member page: `snapshot_date, page, page_size, total_pages, next_page, data[]`.
Member: `mbr_id, first_name, last_name, sex, birth_year, preferred_language,
phone, care_manager, risk_tier, open_gaps[], last_contact_at,
last_contact_outcome, outreach_consent, deceased_date`.
Claims file: `data[]` of `mbr_id, code, service_date, received_date, note`
where note is `closes_gap` or `informational`.

The files have no tenant, source or updated-at field. Tenant comes from the API
key. Source is supplied at ingest.

## Functional requirements [BRIEF]
- Idempotent ingest: replaying any file must not double-count or change results.
- Merge by event time, not file order.
- Every record and query is scoped to a tenant.
- Lookup by member ID, search by care manager, prioritized list.
- `/healthz`, `/readyz`, structured logs, Dockerfile.
- Tests on merge, idempotency and priority logic.
- Minimal admin/status view: ingest runs, counts, rejects.

## Stakeholder rules [STAKEHOLDER]
- `mbr_id` is per source. One person can hold two, so match on name, birth_year and phone too.
- Consent `revoked` or a non-null `deceased_date` means do not contact. If any
  source says so, the golden record must say so.
- `unknown` consent is not an opt-out.
- Consent and deceased status appear on every member response.
- The agent needs gaps, risk tier, care manager, last contact, consent and
  deceased status. Keep the payload to what supports the call decision.
- Normalise mixed timestamp offsets to UTC before comparing.
- No names, phones or member IDs in URLs. Identifying data goes in the body. An
  opaque internal ID in the path is fine.
- No PHI in logs or error messages.
- Wrong merges must be detectable and reversible without losing source records.
- Claims can arrive weeks late, so an open gap may already be met.

## Endpoints [DESIGN]
| Endpoint | Role |
|---|---|
| `POST /v1/ingest/members` | ingest |
| `POST /v1/ingest/claims` | ingest |
| `POST /v1/members/lookup` (body: `mbr_id`) | reader |
| `GET /v1/members/{golden_id}` | reader |
| `POST /v1/members/search` (care manager, paginated) | reader |
| `POST /v1/outreach/priority` (optional care manager) | reader |
| `GET /admin/status` | admin |
| `GET /healthz` (no database call), `GET /readyz` (checks database) | none |
| `GET /` (service status and API docs, no member data) | none |

- Ingest returns `{run_id, received, inserted, unchanged, merged, rejected}`.
- Lookup by any of a person's source IDs returns the same golden record.
- Member responses include `contactable` and `contact_block_reason`.

## Auth [DESIGN]
- `Authorization: Bearer <key>`. Hash the key and look it up in `api_keys`.
- Tenant comes only from the key, never from the body or another header.
- 401 for a missing or invalid key, 403 for the wrong role, 404 for another tenant's record.
- `/admin/status` uses HTTP Basic with the admin key as the password.

## Tables [DESIGN]
All except `tenants` carry `tenant_id`.
- `tenants` (id, name)
- `api_keys` (key_hash unique, role, revoked_at)
- `ingest_runs` (id, file_hash, counts, status, timestamps)
- `source_records` (source, mbr_id, content_hash, payload jsonb, snapshot_date,
  golden_id, match_reason), unique on tenant + source + mbr_id + content_hash.
  Payloads are never overwritten. If identical content appears in a later
  snapshot, only raise `snapshot_date`.
- `golden_members` (golden_id, match fields, served fields)
- `claims` unique on tenant + mbr_id + code + service_date
- `rejects` (run_id, record_index, reason) with no PHI in the reason

## Merge rules [DESIGN]
Never patch a golden record. Rebuild it from its stored source records and
claims each time, so file order and replays cannot change the result.
1. Auto-merge when normalised last name, birth_year and phone agree AND the
   first names are equal or known nickname equivalents. The nickname map is
   small and reviewable and includes Bill/William, Peggy/Margaret and
   Alex/Alejandro. Store the match reason (`exact` or `nickname`).
   Same last name, birth_year and phone with unrelated first names: do not
   merge, flag for review. Never merge on phone + birth_year alone.
2. Same source and `mbr_id` seen again: use the newest `snapshot_date`.
3. Different IDs, same person: newest `last_contact_at` wins. Nulls lose. On a
   tie the lowest `mbr_id` wins. Record any conflicting served field (such as
   `care_manager`) and show it on the status page.
4. Revoked or deceased on any record always wins.
5. Gaps: union across the person's IDs, then apply `closes_gap` claims with the
   same measure code: the gap becomes `closed`. `informational` claims never
   affect gaps.
6. Timestamps after `AS_OF_DATE` (default 2026-12-17): keep the record, flag it,
   and ignore that timestamp when choosing a winner and when ranking.
7. Store claims for unknown members and apply them if the member arrives later.

One transaction per ingest, with `pg_advisory_xact_lock` per tenant.

## Priority order [DESIGN]
Contactable members with open gaps, then risk tier, then most open gaps, then
longest since last contact (never contacted first), then `golden_id`.
Risk tier 4 is the highest risk. This is an assumption, so it is configurable.
Ranking weights live in config, not code: the next stage adds a deadline weight.

## Decisions (resolved)
1. Risk tier 4 is highest. Assumption, configurable.
2. A `closes_gap` claim sets the gap to `closed`. Informational claims do nothing.
3. Tie on `last_contact_at`: lowest `mbr_id` wins; conflicts recorded and shown
   on the status page.

## Known data issues (all pages reviewed)
- Phone numbers are shared by different people, for example (404) 555-0169.
- Two different people are named Hiroshi Saldana (different birth year, sex, phone).
- SYN-M-744031 (2026-12-18) and SYN-M-858695 (2026-12-19) have
  `last_contact_at` after the as-of date.
- The only duplicates are nickname pairs: Bill/William Lindgren, Alex/Alejandro
  Montalvo, Peggy/Margaret Castellano. Their contact times are the same instant
  in different offsets, so the tie rule decides (Bill/William have different
  care managers).
- Two different people are named Hiroshi Galvan as well.
- No file has a deceased member or a member with zero open gaps.
- Files say snapshot 2026-12-11. The scenario says 2026-12-17.
- An `A1C-LAB` claim is informational and must not close GSD.

## Code layout
`auth/ ingest/ merge/ member/ outreach/ admin/`. Keep `Matcher`,
`GoldenRecordBuilder` and `PriorityRanker` as plain Java with no Spring or
database code.

## Expected results (tests on the real files)
- 115 source records become 112 golden records.
- These pairs merge: SYN-M-978123 + SYN-M-922659, SYN-M-972274 + SYN-M-099791,
  SYN-M-250569 + SYN-M-026924.
- The two Hiroshi Saldanas and two Hiroshi Galvans stay separate.
- Lookup of SYN-M-250569 shows BCS-E closed, from the claim on SYN-M-026924.
- SYN-M-623296 keeps EED open. SYN-M-643287 keeps BCS-E open.
- 12 members have revoked consent and are never in the priority list.
- The priority list has 98 members: 112 - 12 revoked - 2 with no open gaps.
- SYN-M-744031 and SYN-M-858695 are kept and flagged; their contact times are
  ignored in merging and ranking.
- Replaying or shuffling all files gives identical results.
- Synthetic fixtures cover a deceased member and a member with zero gaps.
- If an expected number differs, stop and explain. Never change a test just to
  make it pass.

## Required tests
- Replaying every file leaves the same golden records and counts.
- Loading files in any order gives the same result.
- Revoked or deceased on an older record still wins.
- Mixed offsets compare correctly in UTC.
- Same name with different birth year does not merge. Shared phone does not merge.
- `informational` claims leave gaps unchanged.
- Priority excludes revoked and deceased members and keeps `unknown`.
- Tenant A's key cannot read tenant B's member.

## Build order: stop after each slice so I can review, commit and push
1. Skeleton, migrations, auth, health checks, public root page, Dockerfile. I deploy this.
2. Ingest, matching, merge and tests.
3. Lookup, search, priority list and tests.
4. Status page, structured logs, rejects, script that posts all six data files.
5. README: run steps, assumptions, cuts, data issues, architecture note (max 300
   words: 5M records per tenant, queue, backpressure, retries, partial failure,
   what Postgres gives up), AI-usage note (max 150 words).

Stretch, in order: merge audit trail, dead-letter handling, `/metrics`.
Cut: `POST /v1/outcomes`.

## AI-usage log
Keep `AI_LOG.md` with factual notes on what AI produced, what I rejected or
fixed and how I noticed, and what I did myself. Never invent entries. Ask me.
