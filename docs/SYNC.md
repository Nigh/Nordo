# Sync operation and troubleshooting

Each authenticated workspace stores an opaque cursor, tasks, private preferences and ordered pending operations. A client first records local changes and the operation together, then pushes and pulls. Keep mutationId, baseVersion and the submitted payload stable on retry. A device belongs to the authenticated session. The server verifies access on every operation. X-Nordo-User guards browser account changes.

Create, patch, complete, reopen, delete, restore, move and reorder use POST /api/v1/sync/push. A batch contains at most 100 operations. Each result is independent. The same field group conflicts if another version modified it. The committed value wins, and the local operation is retained for review. Deletion blocks stale patches. Only explicit restoration with the current tombstone version may reverse it.

Upgrade the server before syncing missed recurring tasks. `advance` creates the next scheduled occurrence without completing the previous one. Clients retain pending changes if the server does not advertise `advanceVersion: 1`. Completing a missed date reuses any existing successor. Rules based on completion still wait for completion.

GET /api/v1/sync/pull?cursor=... returns at most 500 revisions and a high-water mark in the next cursor. Continue until more is false. GET /api/v1/sync/snapshot returns a consistent full visible dataset. The current full snapshot uses one response. Server event streams carry revision hints only. A membership change invalidates the affected account cursor. The next snapshot removes unavailable lists. Revocation cannot erase an offline device instantly.

Run `docker compose exec nordo /nordo compact` to trim history older than the configured retention. Tombstones and receipts remain. A 410 means resync_required. After a restored epoch, inspect conflicts before resubmitting. A 401 requires authentication. Permission failures require a valid invitation or role. Network failures leave the local database in place. Never clear site data as the first recovery step.

The executable contract is [OpenAPI](../spec/openapi.yaml). [Protocol design](../spec/sync-protocol.md) describes the target behavior and implementation differences.
