package nordo

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"github.com/google/uuid"
	"strconv"
	"time"
)

type Rule struct {
	Frequency, Basis, TimeZone, EndDate string
	Month, Ordinal, Weekday             int
	Interval, MonthDay                  int
	Weekdays                            []int
	LastDayOfMonth                      bool
}

func nextDate(date string, raw any, now time.Time) string {
	var r Rule
	require(json.Unmarshal([]byte(enc(raw)), &r) == nil && validDate(date), 422, "recurrence")
	d, _ := time.Parse(time.DateOnly, date)
	if r.Basis == "completed" {
		loc, e := time.LoadLocation(r.TimeZone)
		require(e == nil, 422, "zone")
		d, _ = time.Parse(time.DateOnly, now.In(loc).Format(time.DateOnly))
	}
	n := r.Interval
	if n == 0 {
		n = 1
	}
	require(n > 0 && n <= 999, 422, "interval")
	switch r.Frequency {
	case "daily":
		d = d.AddDate(0, 0, n)
	case "weekdays":
		for n > 0 {
			d = d.AddDate(0, 0, 1)
			if d.Weekday() != 0 && d.Weekday() != 6 {
				n--
			}
		}
	case "weekly":
		if len(r.Weekdays) == 0 {
			d = d.AddDate(0, 0, 7*n)
		} else {
			days := [8]bool{}
			for _, day := range r.Weekdays {
				require(day > 0 && day <= 7, 422, "day")
				days[day] = true
			}
			for {
				d = d.AddDate(0, 0, 1)
				if d.Weekday() == time.Monday {
					d = d.AddDate(0, 0, 7*(n-1))
				}
				if days[(int(d.Weekday())+6)%7+1] {
					break
				}
			}
		}
	case "monthly", "yearly":
		require(r.Month >= 0 && r.Month <= 12, 422, "month")
		if r.Frequency == "yearly" && r.Month != 0 {
			d = time.Date(d.Year(), time.Month(r.Month), 1, 0, 0, 0, 0, time.UTC)
		}
		if r.Frequency == "yearly" {
			n *= 12
		}
		day := r.MonthDay
		if day == 0 {
			day = d.Day()
		}
		require(day >= 1 && day <= 31, 422, "monthDay")
		last := time.Date(d.Year(), d.Month()+time.Month(n)+1, 0, 0, 0, 0, 0, time.UTC)
		if r.Ordinal != 0 {
			require((r.Ordinal == -1 || r.Ordinal >= 1 && r.Ordinal <= 5) && r.Weekday >= 1 && r.Weekday <= 7, 422, "ordinal")
			for {
				require(last.Year() <= 9999, 422, "date")
				first := last.AddDate(0, 0, 1-last.Day())
				day = 1 + (r.Weekday-int(first.Weekday())+7)%7 + 7*(r.Ordinal-1)
				if r.Ordinal == -1 {
					day = last.Day() - (int(last.Weekday())-r.Weekday+7)%7
				}
				if day <= last.Day() {
					break
				}
				last = time.Date(last.Year(), last.Month()+time.Month(n)+1, 0, 0, 0, 0, 0, time.UTC)
			}
		} else if day > last.Day() || r.LastDayOfMonth {
			day = last.Day()
		}
		d = last.AddDate(0, 0, day-last.Day())
	default:
		panic(failure{422, "frequency"})
	}
	next := d.Format(time.DateOnly)
	require(validDate(next), 422, "date")
	if r.EndDate != "" {
		require(validDate(r.EndDate), 422, "end")
		if next > r.EndDate {
			return ""
		}
	}
	return next
}
func advance(tx *sql.Tx, b M, now time.Time) {
	date := nextDate(str(b["dueDate"]), b["recurrence"], now)
	if date == "" {
		return
	}
	if b["completed"] != true {
		var rule Rule
		check(json.Unmarshal([]byte(enc(b["recurrence"])), &rule))
		zone, err := time.LoadLocation(rule.TimeZone)
		require(err == nil && rule.Basis != "completed" && date <= now.In(zone).Format(time.DateOnly), 422, "recurrence")
	}
	series := str(b["recurrenceId"])
	if series == "" {
		series = str(b["id"])
		b["recurrenceId"] = series
		b["occurrenceKey"] = series + "/0"
	}
	seq, _ := strconv.Atoi(str(b["sequence"]))
	s := strconv.Itoa(seq + 1)
	id := uuid.NewSHA1(uuid.MustParse(series), []byte(s)).String()
	// Imported instances retain their own IDs. Reuse them even after reopening an earlier date.
	var exists bool
	check(tx.QueryRow(`select exists(select 1 from entities where id=?) or
		exists(select 1 from entities where kind='task' and json_extract(body,'$.recurrenceId')=?
			and json_extract(body,'$.sequence')=?)`, id, series, s).Scan(&exists))
	if exists {
		return
	}
	next := M{}
	check(json.Unmarshal([]byte(enc(b)), &next))
	next["id"] = id
	next["dueDate"] = date
	next["completed"] = false
	next["completedAt"] = nil
	next["createdAt"] = nil
	next["sequence"] = s
	next["occurrenceKey"] = series + "/" + s
	if steps, ok := next["steps"].([]any); ok {
		for i, step := range steps {
			if v, ok := step.(M); ok {
				v["completed"] = false
				v["id"] = uuid.NewSHA1(uuid.MustParse(id), []byte(fmt.Sprint(i))).String()
			}
		}
	}
	save(tx, next, map[string]int{}, "")
	// Copy only each member's own reminder, preserving local wall time.
	rows, e := tx.Query("select private,body from entities where kind='personal' and json_extract(body,'$.taskId')=? and private in(select user from members where list=?)", b["id"], b["listId"])
	check(e)
	defer rows.Close()
	reminders := map[string]M{}
	for rows.Next() {
		var user, text string
		check(rows.Scan(&user, &text))
		var pref M
		check(json.Unmarshal([]byte(text), &pref))
		at, e := time.Parse(time.RFC3339Nano, str(pref["reminder"]))
		if e != nil || pref["deletedAt"] != nil {
			continue
		}
		var rule Rule
		check(json.Unmarshal([]byte(enc(b["recurrence"])), &rule))
		zone, e := time.LoadLocation(rule.TimeZone)
		if e != nil {
			zone = time.UTC
		}
		from, _ := time.Parse(time.DateOnly, str(b["dueDate"]))
		to, _ := time.Parse(time.DateOnly, date)
		target := at.In(zone).AddDate(0, 0, int((to.Unix()-from.Unix())/86400))
		shifted := wallTime(target.Format(time.DateOnly)+"T"+at.In(zone).Format("15:04"), zone).Add(time.Duration(at.Second()) * time.Second)
		reminders[user] = M{"id": uuid.NewSHA1(uuid.MustParse(id), []byte(user)).String(), "title": "personal", "listId": b["listId"], "taskId": id, "entityType": "personal", "reminder": shifted.UTC().Format(time.RFC3339Nano)}
	}
	check(rows.Err())
	check(rows.Close())
	for user, pref := range reminders {
		save(tx, pref, map[string]int{}, user)
	}
}

// Resolve a calendar appointment in a DST gap by shifting it forward.
// During an overlap use the first matching instant.
func wallTime(s string, loc *time.Location) time.Time {
	wall, e := time.Parse("2006-01-02T15:04", s)
	check(e)
	_, before := wall.Add(-24 * time.Hour).In(loc).Zone()
	_, after := wall.Add(24 * time.Hour).In(loc).Zone()
	first := wall.Add(-time.Second * time.Duration(before)).In(loc)
	second := wall.Add(-time.Second * time.Duration(after)).In(loc)
	if first.Format("2006-01-02T15:04") == s {
		return first
	}
	if second.Format("2006-01-02T15:04") == s {
		return second
	}
	return first
}
