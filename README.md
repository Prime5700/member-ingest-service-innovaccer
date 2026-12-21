# member-ingest-service-innovaccer

Ingests synthetic member exports and claims for a fictional Medicare Advantage plan,
merges them into one golden record per person, and serves them to a care-gap outreach
agent. Java 21, Spring Boot 4, plain SQL (`JdbcClient`), PostgreSQL (Neon), Flyway.
The full brief and agreed decisions are in [`SPEC.md`](SPEC.md).

**Live:**
- https://member-ingest-service-innovaccer.ankitkumar.click/
- https://member-ingest-service-innovaccer.onrender.com/

The root page shows service status and the API, never member data. The service runs on
Render's free tier, so the first request after about 15 idle minutes can take 30–60 s
while Render and Neon wake up.

## API

Send `Authorization: Bearer <key>`. The tenant comes only from the key. Identifying
data (member IDs, care managers) travels in request bodies, never in URLs. Errors are
`application/problem+json` with fixed text: 401 missing or bad key, 403 wrong role, 404
not found or another tenant's record.

| Endpoint | Role | Body / notes |
|---|---|---|
| `POST /v1/ingest/members?source=export` | ingest | A member page file as is. Idempotent. |
| `POST /v1/ingest/claims?source=claims` | ingest | The claims file as is. Idempotent. |
| `POST /v1/members/lookup` | reader | `{"mbr_id": …, "source": optional}`. Any of a person's IDs gives the same record. |
| `GET /v1/members/{golden_id}` | reader | Opaque internal ID only. |
| `POST /v1/members/search` | reader | `{"care_manager": …, "limit": 1-200, "cursor": …}`. Case and accents ignored. |
| `POST /v1/outreach/priority` | reader | Optional `{"care_manager": …, "limit": 1-200}`. |
| `GET /admin/status` | admin | HTTP Basic, admin key as password. HTML in a browser, JSON otherwise. |
| `GET /healthz`, `GET /readyz` | none | Liveness (no DB) and readiness (DB). |

Ingest returns `{run_id, received, inserted, unchanged, merged, rejected}`. Member
responses always include `contactable`, `contact_block_reason`, consent and deceased
status.

## Run

**Tests** (Java 21 and Docker; Testcontainers starts Postgres):

```
./mvnw verify
```

**Locally** with Docker Compose (app + Postgres, 512 MB limit like Render):

```
# How to make keys: see "API keys" below.
BOOTSTRAP_KEYS='mytenant:ingest:<key1>;mytenant:reader:<key2>;mytenant:admin:<key3>' docker compose up --build
```

**Load the six data files** (the key is read from `INGEST_KEY`, never an argument):

```
INGEST_KEY=<ingest key> bash scripts/post-data.sh http://localhost:8080          # bash
$env:INGEST_KEY = '<ingest key>'; ./scripts/post-data.ps1 -BaseUrl http://localhost:8080   # PowerShell 7
```

**Try it:**

```
curl -s -X POST http://localhost:8080/v1/members/lookup -H "Authorization: Bearer $READER_KEY" \
  -H 'Content-Type: application/json' -d '{"mbr_id":"SYN-M-250569"}'
curl -s -X POST http://localhost:8080/v1/outreach/priority -H "Authorization: Bearer $READER_KEY"
curl -s -u "admin:$ADMIN_KEY" http://localhost:8080/admin/status
```

## API keys

There is no endpoint to create keys. The service reads them from the `BOOTSTRAP_KEYS`
environment variable **at startup**, so restart (locally) or redeploy (Render) after
changing it. Only the SHA-256 hash of each key is stored.

**Format:** `tenant:role:key` entries separated by `;`.
- `tenant`: lowercase `a-z 0-9 _ -`, up to 63 characters. A new name creates the tenant.
- `role`: `ingest` (load files), `reader` (members and priority list), or `admin`
  (`/admin/status`). A key has one role, so a tenant usually has three keys.
- `key`: at least 32 characters, random. Generate one per entry:

```
openssl rand -hex 24                                                                      # bash
-join ([Security.Cryptography.RandomNumberGenerator]::GetBytes(24) | % { $_.ToString('x2') })   # PowerShell 7
```

**Example** with a second tenant, which the cross-tenant 404 check needs:

```
BOOTSTRAP_KEYS='mytenant:ingest:<key1>;mytenant:reader:<key2>;mytenant:admin:<key3>;othertenant:reader:<key4>'
```

Put real keys only in the Render dashboard or in a git-ignored `.env` file, never in a
committed file.

**Revoking:** removing an entry from `BOOTSTRAP_KEYS` does not revoke the key, because
startup only adds keys. Hash the key locally, so the raw key never reaches the database
or its logs, then mark it revoked:

```
printf %s '<key>' | sha256sum          # the 64-character hex value is the key_hash
UPDATE api_keys SET revoked_at = now() WHERE key_hash = '<key_hash>';
```

A revoked key stays revoked even if it is still listed in `BOOTSTRAP_KEYS`, but remove
it from there too.

## Try it in Postman

[`postman/member-ingest-service.postman_collection.json`](postman/member-ingest-service.postman_collection.json)
has a request for every endpoint, in the order to run them. It contains no keys.

1. **Import:** Postman → **Import** → **Link**, and paste
   `https://raw.githubusercontent.com/Prime5700/member-ingest-service-innovaccer/main/postman/member-ingest-service.postman_collection.json`
   (or download the file and drop it in).
2. **Set the variables** in a Postman Environment, with the keys marked *secret*:

   | Variable | Value |
   |---|---|
   | `base_url` | Preset to the live URL. Use `http://localhost:8080` for Docker Compose. |
   | `ingest_key`, `reader_key`, `admin_key` | Keys of one tenant, from `BOOTSTRAP_KEYS` (see [API keys](#api-keys)) |
   | `tenant_b_reader_key` | A reader key of a second tenant (only for the 404 check) |

   `golden_id` and `next_cursor` are filled in by the requests themselves.
3. **Run the folders in order:** health, load data, re-load, lookup, get and search,
   priority, today's 20, admin status, errors. The collection has no tenant of its own, so you need
   keys for a deployment you run (the live service's keys are not public).
   `/admin/status` uses Basic Auth (any username, admin key as password); the collection
   sets that up.
4. **Load the full data.** The ingest requests carry a two-record example. For the full
   test, replace the body with the whole contents of each `data/members_page_N.json`,
   then `data/recent_claims.json`, or load them with `scripts/post-data.*` above.

Each request checks its status code. Some check more: re-load inserts nothing, both
nickname IDs give the same `golden_id`, BCS-E is closed, and the priority total is 98.
**Run collection** (Collection Runner) runs them all.

## Deploy

Render free tier, running a **GraalVM native image** ([`Dockerfile.native`](Dockerfile.native)).
On Render's 0.1 CPU the JVM build took about 134 s to start; the native image starts in
about 3 s and uses about 70 MB of RAM instead of about 180 MB. The native build needs about
5 GB of RAM, more than Render's builders give, so it is built locally and pushed to a
public Docker Hub repo. Render only pulls it (`runtime: image` in [`render.yaml`](render.yaml)).
The image holds no secrets: everything comes from environment variables.

**1. Build** (Docker with at least 8 GB of memory; about 5 minutes):

```
docker build -f Dockerfile.native -t member-ingest-native .
```

**2. Smoke-test against Neon** with Render's limits. Put the variables below in a
git-ignored `.env.native` (`KEY=value`, no quotes):

```
docker run --rm -p 8080:8080 --cpus=0.1 --memory=512m --env-file .env.native member-ingest-native
curl http://localhost:8080/readyz        # {"database":"UP","status":"UP"}
```

**3. Push** (`docker login` prompts for a Docker Hub access token with Read & Write access):

```
docker login -u <dockerhub-user>
docker tag member-ingest-native docker.io/<dockerhub-user>/member-ingest-service-innovaccer:latest
docker push docker.io/<dockerhub-user>/member-ingest-service-innovaccer:latest
```

To be able to roll back, also push a version tag (for example, the short git hash).

**4. Render, one time:** set `image.url` in `render.yaml` and create a Blueprint from it, or
create **New → Web Service → Existing Image** with the same URL. Health check path:
`/healthz`. Enter the variables below.

**5. Every release:** build, push, then **Manual Deploy → Deploy latest reference** (or
call the service's Deploy Hook URL). Render does not redeploy when a new image is pushed.

**Native image notes**
- Spring AOT decides at build time which classes JSON needs. A handler that returns
  `ResponseEntity<?>` hides its body type, so register that type with
  `@RegisterReflectionForBinding` (see `StatusController`).
- The JVM build (`Dockerfile`, `docker compose up`) still works and is what the tests use.

Set these in the Render dashboard, never in a file. See [`.env.example`](.env.example).

| Variable | Value |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Neon **pooled** URL (`-pooler` host), `sslmode=require` |
| `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD` | Neon **direct** URL for migrations (optional; defaults to `DB_URL`) |
| `BOOTSTRAP_KEYS` | `tenant:role:key;…`, read at startup. See [API keys](#api-keys). |
| `LOG_FORMAT` | `ecs` for JSON log lines (set in `render.yaml`) |
| `AS_OF_DATE` | Optional, default `2026-12-17` |

## How merging works

- Every ingest is one transaction holding `pg_advisory_xact_lock` for the tenant.
- Source records are stored as received and never overwritten. Identical content in a
  later snapshot only raises `snapshot_date`.
- Golden records are never patched. The affected ones are rebuilt from their stored
  source records and claims, so replays and load order cannot change the result.
- Auto-merge needs the same normalised last name, birth year and phone, and a first name
  that is equal or a known nickname (Bill/William, Peggy/Margaret, Alex/Alejandro). An
  unrelated first name in the same block is flagged for review, not merged.
- Within a person, the newest valid `last_contact_at` (compared in UTC) supplies the
  served fields; a tie goes to the lowest `mbr_id`. Disagreements are recorded and shown
  on the status page.
- Revoked consent or a `deceased_date` on any record, older ones included, always wins.
- A wrong merge is reversed with a `split` row in `merge_overrides` and a rebuild. No
  source record is lost, and the split survives later rebuilds.

## Today's 20 and the deadline boost

`POST /v1/outreach/todays-20` (reader, optional `{"care_manager": …}`) returns the top 20
contactable members with open gaps for each care manager. It is computed at read time and
does not affect `/v1/outreach/priority`.

- **Base score:** a number that sorts exactly like the priority list. By default it is
  `(tier + 1) * 1000 + open gaps`, plus time since contact as a fraction.
- **Boost:** the score is multiplied by 1.5 when the run date is 0 to 30 days before the
  gap's measure-year end (31 December). It is flat: not per gap, not tied to risk tier.
- **Run date:** today in America/Chicago, never the snapshot or as-of date.
- **Measure year:** the files give gaps no year, so it is the year of the member's newest
  `snapshot_date` (an assumption).
- While every gap is in 2026, everyone gets the same boost and the order does not change.

| Variable | Default | |
|---|---|---|
| `BOOST_ENABLED` | `false` | `true` on the live service |
| `BOOST_MULTIPLIER` | `1.5` | |
| `DEADLINE_WINDOW_DAYS` | `30` | |
| `RUN_DATE_OVERRIDE` | none | `YYYY-MM-DD`, for testing only |

## Assumptions

- Risk tier 4 is the highest risk. It is configurable: `app.priority.higher-tier-is-higher-risk`.
- The priority order lives in config (`app.priority.order`): risk tier, then open gaps,
  then longest since contact (never contacted first), then `golden_id`.
- Times after `AS_OF_DATE` are kept and flagged, ignored when choosing a winner, and
  rank after every real contact time (calling someone just contacted is the worse error).
- `closes_gap` claims close the same measure code, whatever their date relative to the
  snapshot (claims arrive late). A claim with a service date after `AS_OF_DATE` is ignored and flagged.
- Claims match members by `mbr_id` across member sources. If one `mbr_id` belongs to two
  people, the claim is not applied and both records are flagged.
- Duplicate claims are combined: `closes_gap` wins and the earliest `received_date` is kept.
- A record with missing or unknown consent is rejected rather than guessed.
- `golden_id` is UUIDv5 of the tenant and the person's lowest source key, so it does not
  depend on load order. It changes only if a lower ID joins the person.

## Cuts

- `POST /v1/outcomes` (cut in the spec).
- No endpoint to add or revoke merge overrides: insert a row, then rebuild.
- Stretch items not done: merge audit trail, dead-letter handling, `/metrics`.
- The priority list is ranked in memory per request. That is fine at this size; see below.

## Data issues found

- Phone numbers are shared by different people, for example (404) 555-0169.
- Two different Hiroshi Saldanas and two different Hiroshi Galvans (different birth years).
- The only duplicates are three nickname pairs whose contact times are the same instant in
  different offsets, so the tie rule decides. Bill/William have different care managers.
- SYN-M-744031 and SYN-M-858695 have `last_contact_at` after the as-of date.
- Files say snapshot 2026-12-11; the scenario's as-of date is 2026-12-17.
- No deceased members and no zero-gap members in the files; synthetic test fixtures cover both.
- The `A1C-LAB`, `FLU` and `AWV` claims are informational and match no open gap, so the
  "informational claims do nothing" rule is also tested on a synthetic fixture.
- Only three offsets appear: `Z`, `-05:00`, `-06:00`. 21 members were never contacted.

## Expected results (checked by tests on the real files)

115 source records become 112 golden records. The three nickname pairs merge; the
Hiroshis stay separate. SYN-M-250569 shows BCS-E closed. 12 revoked members are never
listed, and the priority list has 98 members. Replaying or shuffling files gives
identical results.

## Architecture note: 5M records per tenant

Today each ingest request is processed synchronously in one transaction. At 5M records
per tenant I would split acceptance from processing. The API would store the raw file
(object storage, hash as key) and enqueue a job, returning `202` with the run ID; a
replayed file with the same hash is a no-op. Workers would consume per-tenant
partitions, so one tenant's backfill cannot starve another, and a bounded queue gives
backpressure: when it is full the API answers `429` with `Retry-After`, which the client
script already retries.

Each job would commit in chunks of a few thousand records, each chunk its own
transaction under the tenant lock. Because source records are append-only and golden
records are rebuilt from them, a failed chunk can simply be retried; a record that keeps
failing goes to a dead-letter table with a PHI-free reason, and the run ends as
`partial`, not lost. Rebuilds already touch only the affected blocks (last name, birth
year, phone), which keeps them proportional to the change, not to the tenant.

Reads would move off the request path. The priority list would come from a
materialised, indexed ranking refreshed after each run, instead of ranking in memory.
Search would use keyset paging on an index, as it does now.

What Postgres gives up here: one primary takes every write, so ingest throughput is capped
by that node; the advisory lock serialises a tenant's writes; JSONB gaps and flags are
convenient but slower to filter than normalised tables; and very large tenants eventually
need partitioning by tenant or a separate store for raw payloads. In exchange we keep
transactions, constraints that enforce idempotency, and one system to operate.

## AI usage

_Pending: to be written from the author's own account (see `AI_LOG.md`)._
