# Nordo exchange format v1

The UTF-8 JSON root is an object with format "nordo", integer version 1 and items, an array of list, task and personal entities. See [OpenAPI](openapi.yaml) for the field types. Steps and recurrence are nested in their task. A completed task is a history record. Dates are calendar dates, reminder timestamps are RFC 3339 instants. Android local exports may carry myDayDate and reminder on the task. Server import separates these into private rows. Invitations, membership, sessions and credentials are outside the format.

An inbox entry maps to the current user's Inbox. Imported lists are private. Importers skip known IDs and ignore tombstones. Server and Web derive destination UUIDs from the user ID and "import/" followed by the source UUID. A missing list maps to Inbox. Preview precedes the transaction. The server POST /import/preview performs the same writes and rolls back. A subsequent POST /import validates again. A concurrent change can affect counts. Web and Android write locally in one transaction. Subsequent network replay can have per-record conflicts.

CSV uses UTF-8 with optional BOM, comma separators, doubled quotes, and quoted multiline fields. The title column is required. Columns id, notes, dueDate, completed and important are optional. Flat imports go to Inbox. Export includes listId for reference. JSON is preferred for preserving history and hierarchical data. Spreadsheet-dangerous leading characters are escaped when exporting CSV.

Review [migration](../docs/MIGRATION.md) for the optional Microsoft Graph tool and field limitations.

Android uses ?mode=login on preview and commit. Match Inbox and unique private lists by name. Skip known IDs and equivalent tasks (including ordered steps, recurrence and personal fields, excluding IDs, sort order and audit timestamps). Never overwrite server records.
