package nordo

import (
	"database/sql"
	"encoding/csv"
	"encoding/json"
	"github.com/google/uuid"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"
)

type Archive struct {
	Format  string `json:"format"`
	Version int    `json:"version"`
	Items   []M    `json:"items"`
}

func csvValue(s string) string {
	if len(s) > 0 && strings.ContainsAny(s[:1], "=+-@\r\t") {
		return "'" + s
	}
	return s
}
func (a *App) export(w http.ResponseWriter, r *http.Request, u account) {
	rows, e := a.DB.Query("select body from entities where list in(select list from members where user=?) and private in('',?) order by revision", u.ID, u.ID)
	check(e)
	defer rows.Close()
	out := Archive{"nordo", 1, []M{}}
	for rows.Next() {
		var text string
		check(rows.Scan(&text))
		var b M
		check(json.Unmarshal(visibleBody(text, u), &b))
		if b["deletedAt"] == nil {
			out.Items = append(out.Items, b)
		}
	}
	check(rows.Err())
	if r.URL.Query().Get("format") != "csv" {
		reply(w, out)
		return
	}
	w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	writer := csv.NewWriter(w)
	check(writer.Write([]string{"id", "title", "notes", "dueDate", "completed", "important", "listId"}))
	for _, b := range out.Items {
		if b["entityType"] == "task" {
			check(writer.Write([]string{str(b["id"]), csvValue(str(b["title"])), csvValue(str(b["notes"])), str(b["dueDate"]), strconv.FormatBool(b["completed"] == true), strconv.FormatBool(b["important"] == true), str(b["listId"])}))
		}
	}
	writer.Flush()
	check(writer.Error())
}
func readArchive(r *http.Request, u account) Archive {
	var ar Archive
	if strings.HasPrefix(r.Header.Get("Content-Type"), "text/csv") {
		rows, e := csv.NewReader(r.Body).ReadAll()
		require(e == nil && len(rows) > 0, 422, "csv")
		ar = Archive{"nordo", 1, []M{}}
		for i, row := range rows[1:] {
			b := M{"id": uuid.NewSHA1(uuid.MustParse(u.ID), []byte(enc(row)+strconv.Itoa(i))).String(), "entityType": "task", "listId": u.Inbox}
			for j, v := range row {
				k := strings.TrimPrefix(rows[0][j], "\ufeff")
				switch k {
				case "title", "notes":
					b[k] = v
				case "dueDate", "id":
					if v != "" {
						b[k] = v
					}
				case "completed", "important":
					if v != "" {
						x, e := strconv.ParseBool(v)
						require(e == nil, 422, "csv_bool")
						b[k] = x
					}
				}
			}
			ar.Items = append(ar.Items, b)
		}
	} else {
		decode(r, &ar)
	}
	require(ar.Format == "nordo" && ar.Version == 1 && len(ar.Items) > 0 && len(ar.Items) <= 100000, 422, "format")
	return ar
}
func (a *App) importData(w http.ResponseWriter, r *http.Request, u account, preview bool) {
	ar := readArchive(r, u)
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	ids := map[string]string{}
	seen := map[string]bool{}
	skip := 0
	for _, b := range ar.Items {
		id := str(b["id"])
		require(uuid.Validate(id) == nil && !seen[id], 422, "id")
		seen[id] = true
		if b["deletedAt"] != nil {
			skip++
			continue
		}
		delete(b, "legacyList")
		kind := str(b["entityType"])
		require(kind == "list" || kind == "tag" || kind == "task" || kind == "personal", 422, "kind")
		if kind == "list" || kind == "tag" {
			delete(b, "doing")
			delete(b, "reminder")
			delete(b, "myDayDate")
			delete(b, "taskId")
		}
		if kind == "task" {
			delete(b, "taskId")
		}
		if kind != "list" {
			delete(b, "inbox")
		}
		if kind == "task" && str(b["recurrenceId"]) != "" {
			require(uuid.Validate(str(b["recurrenceId"])) == nil, 422, "series")
		}
		validate(b)
		if kind == "list" && b["inbox"] == true {
			ids[id] = u.Inbox
			skip++
			continue
		}
		ids[id] = uuid.NewSHA1(uuid.MustParse(u.ID), []byte("import/"+id)).String()
	}
	// Personal fields from local Android exports must never enter shared task bodies.
	for _, b := range ar.Items {
		if b["entityType"] != "task" || b["deletedAt"] != nil {
			continue
		}
		if b["doing"] == true || b["myDayDate"] != nil || b["reminder"] != nil {
			pid := uuid.NewSHA1(uuid.MustParse(str(b["id"])), []byte(u.ID)).String()
			if !seen[pid] {
				ids[pid] = pid
				ar.Items = append(ar.Items, M{"id": pid, "entityType": "personal", "taskId": b["id"], "title": "personal", "listId": b["listId"], "doing": b["doing"] == true, "myDayDate": b["myDayDate"], "reminder": b["reminder"]})
			}
		}
		delete(b, "myDayDate")
		delete(b, "reminder")
		delete(b, "doing")
	}
	added := 0
	login := r.URL.Query().Get("mode") == "login"
	skipped := map[string]bool{}
	personal := map[string]M{}
	matches := map[string]bool{}
	if login {
		for _, b := range ar.Items {
			if b["entityType"] == "personal" && b["deletedAt"] == nil {
				personal[str(b["taskId"])] = b
			}
		}
		rows, err := tx.Query(`select t.list,t.body,coalesce(p.body,'{}') from entities t
            join members m on t.list=m.list and m.user=? and m.role='owner'
            left join entities p on p.kind='personal' and p.private=m.user
              and json_extract(p.body,'$.taskId')=t.id and json_extract(p.body,'$.deletedAt') is null
            where t.kind='task' and json_extract(t.body,'$.deletedAt') is null`, u.ID)
		check(err)
		defer rows.Close()
		for rows.Next() {
			var list, body, priv string
			check(rows.Scan(&list, &body, &priv))
			var task, details M
			check(json.Unmarshal([]byte(body), &task))
			check(json.Unmarshal([]byte(priv), &details))
			matches[taskKey(list, task, details)] = true
		}
		check(rows.Err())
	}
	for _, kind := range []string{"list", "tag", "task", "personal"} {
		for _, b := range ar.Items {
			if b["entityType"] != kind || b["deletedAt"] != nil {
				continue
			}
			old := str(b["id"])
			id := ids[old]
			if id == u.Inbox {
				continue
			}
			if login && kind == "list" {
				var existing string
				err := tx.QueryRow(`select e.id from entities e join members m on e.id=m.list where m.user=? and m.role='owner' and e.kind='list' and e.id in (?,?) order by e.id=? desc limit 1`, u.ID, id, old, id).Scan(&existing)
				if err == sql.ErrNoRows {
					err = tx.QueryRow(`select min(e.id) from entities e join members m on e.id=m.list where m.user=? and m.role='owner' and e.kind='list' and e.id<>? and json_extract(e.body,'$.title')=? and json_extract(e.body,'$.deletedAt') is null and (select count(*) from members where list=e.id)=1 having count(*)=1`, u.ID, u.Inbox, b["title"]).Scan(&existing)
				}
				if err == nil {
					ids[old] = existing
					skip++
					continue
				}
				if err != sql.ErrNoRows {
					check(err)
				}
			}
			list := ids[str(b["listId"])]
			if list == "" {
				list = u.Inbox
			}
			if kind == "list" {
				list = id
			}
			private := ""
			if kind == "personal" {
				private = u.ID
				if skipped[str(b["taskId"])] {
					skip++
					continue
				}
				task := ids[str(b["taskId"])]
				require(task != "", 422, "task")
				b["taskId"] = task
				id = uuid.NewSHA1(uuid.MustParse(task), []byte(u.ID)).String()
			}
			var count int
			check(tx.QueryRow("select count(*) from entities where id=? or (id=? and list in(select list from members where user=?) and private in('',?))", id, old, u.ID, u.ID).Scan(&count))
			if login && kind == "task" {
				var known int
				check(tx.QueryRow("select count(*) from merged where user=? and source=?", u.ID, old).Scan(&known))
				key := taskKey(list, b, personal[old])
				if count > 0 || known > 0 || matches[key] {
					if count == 0 && known == 0 {
						exec(tx, "insert into merged values(?,?)", u.ID, old)
					}
					skipped[old] = true
					skip++
					continue
				}
			}
			if count > 0 {
				skip++
				continue
			}
			if kind == "list" {
				exec(tx, "insert into members values(?,?,'owner')", id, u.ID)
			}
			require(role(tx, u.ID, list) == "owner", 403, "list")
			b["id"] = id
			b["listId"] = list
			if series := str(b["recurrenceId"]); series != "" {
				b["recurrenceId"] = uuid.NewSHA1(uuid.MustParse(u.ID), []byte("import/"+series)).String()
				b["occurrenceKey"] = str(b["recurrenceId"]) + "/" + str(b["sequence"])
			}
			fields := map[string]int{}
			for k := range b {
				fields[field(k)] = -1
			}
			if kind == "task" {
				for _, o := range tagOwners(b) {
					if o["tagIds"] != nil {
						mapped := []any{}
						for key := range tagSet(o["tagIds"]) {
							if ids[key] != "" {
								mapped = append(mapped, ids[key])
							}
						}
						o["tagIds"] = mapped
					}
				}
			}
			checkTags(tx, b)
			save(tx, b, fields, private)
			added++
		}
	}
	if !preview {
		check(tx.Commit())
	}
	reply(w, M{"added": added, "skipped": skip, "preview": preview})
}

func taskKey(list string, b, p M) string {
	var steps []any
	raw, _ := b["steps"].([]any)
	for _, x := range raw {
		s := x.(M)
		steps = append(steps, []any{s["title"], s["completed"]})
	}
	var rule Rule
	if b["recurrence"] != nil {
		check(json.Unmarshal([]byte(enc(b["recurrence"])), &rule))
		if rule.Interval == 0 {
			rule.Interval = 1
		}
		if rule.Basis == "" {
			rule.Basis = "scheduled"
		}
		if len(rule.Weekdays) == 0 {
			rule.Weekdays = nil
		} else {
			slices.Sort(rule.Weekdays)
		}
		if rule.MonthDay == 0 && validDate(b["dueDate"]) {
			d, _ := time.Parse(time.DateOnly, str(b["dueDate"]))
			rule.MonthDay = d.Day()
		}
	}
	stamp := str(p["reminder"])
	if t, e := time.Parse(time.RFC3339Nano, stamp); e == nil {
		stamp = t.UTC().Format(time.RFC3339Nano)
	}
	return digest(enc([]any{list, b["title"], str(b["notes"]), b["completed"] == true, b["important"] == true, b["dueDate"], b["dueTime"], b["timeZone"], rule, steps, stamp, p["myDayDate"]}))
}
