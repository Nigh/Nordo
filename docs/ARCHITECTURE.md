# Architecture

Android Compose observes a Room query through a ViewModel. Web Svelte components subscribe to Dexie liveQuery. Each connected workspace writes the visible change and an operation in a single local transaction. Android local mode never schedules server work. Switching to a different server or user opens a different database.

The Go binary uses net/http, database/sql and modernc.org/sqlite. It serves the embedded Web build at the origin root. With no web build tag it serves only API and health routes. The production binary has no JavaScript runtime dependency.

SQLite WAL serializes writes. The current server uses one database connection, so snapshot and maintenance duration affect other requests. Entity JSON includes metadata, embedded steps and recurrence. Membership and private preference rows have independent authorization. Each operation persists field versions, entity changes, a receipt and a global revision in one transaction. SSE carries a revision hint. Clients recover using pull and snapshots.

The service assumes one writer process per data directory and a local filesystem. Horizontal replication and multiple simultaneous servers on the same volume are unsupported. See [wire format](../spec/openapi.yaml) and [sync](SYNC.md).
