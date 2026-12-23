# Backup and recovery

A JSON export transfers user content. A SQLite backup covers the whole instance and includes account data. Protect both like private documents.

```sh
docker compose exec -T nordo /nordo backup
docker compose exec -T nordo /nordo check
```

The first command prints a new path under /data. The server uses SQLite VACUUM INTO and validates integrity, schema version and foreign keys before renaming the file. Copy the completed file off the server with `docker compose cp nordo:/data/backup-NAME.sqlite ./backup-NAME.sqlite`. Replace NAME with the exact filename. Never copy a live main DB alone. Schedule the backup command from host cron and monitor free space. Backups are retained until the operator removes them.

For recovery, preserve the current volume. Place the chosen backup in /data first. To recover an external file use `docker compose cp ./backup.sqlite nordo:/data/recovery.sqlite` and ensure UID 10001 can read it.

```sh
docker compose stop nordo
docker compose run --rm --no-deps nordo restore /data/recovery.sqlite
docker compose run --rm --no-deps nordo check
docker compose up -d
```

The CLI refuses restoration while another service holds the lock. It checks the backup, makes a rollback copy, restores business tables transactionally, expires sessions and invitations and rotates the history epoch. Sign in again, verify list counts, review conflicts and confirm that clients have refreshed. Keep local exports before restoring an older backup. Changes made after the backup can be absent from the restored server.

Back up the outbound webhook key from the data directory (webhook.key) separately with restricted access. Database restore disables all webhooks and discards pending deliveries. Review destinations and rotate tokens before enabling them again, especially if the key was lost or a token was revoked after the backup. Inbound tokens are stored as digests.
