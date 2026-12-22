package main

import "testing"

func TestConvert(t *testing.T) {
	in := task{ID: "a", Title: "Work", Importance: "high", DueDateTime: date{"2026-12-23T00:00:00", "UTC"}, HasAttachments: true, IsReminderOn: true, ReminderDateTime: date{"2026-12-22T16:45:00.0000000", "UTC"}}
	out, w := convert(in, id("list"), []step{{"b", "Email", true}})
	if out["reminder"] != "2026-12-22T16:45:00Z" || out["dueDate"] != "2026-12-23" || out["important"] != true || len(w) != 1 || len(out["steps"].([]obj)) != 1 {
		t.Fatal(out, w)
	}
}
