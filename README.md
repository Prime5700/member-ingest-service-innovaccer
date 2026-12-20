# member-ingest-service-innovaccer

Ingests synthetic member exports and claims, merges them into one golden record
per person, and serves them to a care-gap outreach agent. See `SPEC.md`.

Work in progress: the full README (run steps, assumptions, architecture) comes in slice 5.

## Run tests

Needs Java 21 and Docker (Testcontainers starts Postgres).

```
./mvnw verify
```

## Configuration

All settings come from environment variables; see `.env.example`. Never commit `.env`.
