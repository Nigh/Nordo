# Data migration

Start with a JSON export and a backup of the destination. Web settings and Android local settings provide file selection, preview and transactional import. Review the preview, then verify completed tasks, dates, steps and reminders. The default duplicate policy skips known IDs. CSV is a flat interchange format with a required title header. UTF-8, quoted commas and multiline notes are accepted. JSON preserves more information. Keep the original file. Credentials and membership are excluded.

The server supports GET /api/v1/export with optional ?format=csv. POST the file to /api/v1/import/preview and then /api/v1/import with Content-Type application/json or text/csv, authenticated session and X-Nordo: 1. The maximum upload is 64 MiB. Preview uses a transaction and rolls it back.

## Microsoft To Do

[Outlook mailbox export](https://support.microsoft.com/en-gb/outlook/export-your-outlook-com-mailbox) produces a PST file. Nordo does not parse PST. The separate importer reads [Graph tasks](https://learn.microsoft.com/en-us/graph/api/resources/todotask?view=graph-rest-1.0) and [checklist items](https://learn.microsoft.com/en-us/graph/api/todotask-list-checklistitems?view=graph-rest-1.0).

1. Register a Microsoft public client application for your account type. Enable public client flows and delegated Tasks.Read. Tenant policy may require approval.
2. Run the following with your own public client ID and a new output path.

```sh
cd server
go run ./cmd/nordo-import-microsoft --client-id YOUR_CLIENT_ID --out ../dist/microsoft.json
```

3. Follow the Microsoft device code prompt in your own browser. Give consent only to the application you configured. The access token remains in process memory.
4. Read the warnings on stderr. Import the resulting JSON after checking a small sample.

The tool follows Graph pagination, retries throttled requests, maps titles, notes, importance, steps, completion, due dates, recognized reminder zones and supported recurrence patterns. HTML is plain text. Attachments, My Day, permissions, linked resources, categories, numbered and relative recurrence are not fully transferable. Unknown Windows zone names may require manual reminder entry. No Microsoft credentials are used during ordinary Nordo operation. Live account migration has not been verified in this checkout.
