# Performance measurements

Local Linux amd64, Intel Core Ultra 7 265K. Run make benchmark for a fresh comparison. Initial ten-iteration samples, Go 1.27.5, SQLite WAL, 100 lists, 10,000 tasks and 20,000 nested steps.

| Operation | Measured mean |
|---|---:|
| Fetch 100 records and scan rows | 52.4 µs |
| Full snapshot into HTTP test recorder | 18.79 ms |
| 100 separate local server mutations | 11.00 ms |

The snapshot transferred about 4.49 MB and allocated 33.2 MB cumulatively per operation. It is buffered in memory. Network latency, password hashing and browser rendering are outside these numbers. Argon2id requires additional memory during login. The server limits concurrent hashes.

Initial amd64 container reported 18.7 MB disk usage, 5.62 MB compressed content. One idle reading after startup showed 11,552 KiB VmRSS from /proc and 0.00% CPU in docker stats. The initial unsigned release was 8.7 MiB. Build sizes vary by revision. See IMPLEMENTATION_PLAN.md for the latest artifact measurements. These are observations rather than guarantees.

On Chrome 158 using a real instance, the recovery script imported 10,000 task rows. Across 20 exact-title searches, median time from Playwright input to a visible row was 5.0 ms, P95 8.2 ms. The view initially renders 100 matching rows and loads subsequent batches on request. This sample excludes initial download and IndexedDB population.

API 35 x86_64 KVM emulator, in-memory Room with 10,000 rows and two steps each. Two runs gave single write plus read P95 1.52 and 2.37 ms over 20 operations. Materializing 10,000 complete rows took 195 ms on both runs. Full materialization exceeds the 100 ms query target. These are DB operations, excluding UI rendering and physical flash storage.

After moving common filters into Room and limiting initial visible results to 100, the 10,000-task AVD first page took 9 ms. Single update plus read P95 was 1.918 ms. A separate full read still took 275 ms. Large exports, advanced filters and broad searches can do more work than a normal list page.

## Local delivery sample

Final amd64 image disk usage 18.8 MB, content 5.68 MB. Fresh read-only container with tmpfs data after a health probe showed VmRSS 11,448 KiB and one idle Docker CPU sample of 0.00%. Embedded Go binary 12,955,808 bytes on amd64 and 12,189,856 bytes on arm64. PWA directory 516,509 bytes including directory entries. Debug APK 16,262,344 bytes and unsigned release APK 9,132,443 bytes. Chrome after restore with 10,000 imported tasks measured 5.79 ms median and 8.50 ms P95 on 20 searches. These are local observations, not throughput or battery guarantees.
