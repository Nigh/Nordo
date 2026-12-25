package nordo

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"github.com/google/uuid"
	"net/http"
	"strings"
	"time"
)

type Mutation struct {
	MutationID, DeviceID, EntityID, EntityType, Operation string
	BaseVersion                                           int
	Patch                                                 M
}

func save(tx *sql.Tx, b M, fields map[string]int, private string) {
	var rev int
	check(tx.QueryRow("update settings set v=v+1 where k='revision' returning v").Scan(&rev))
	now := time.Now().UTC().Format(time.RFC3339Nano)
	if b["createdAt"] == nil {
		b["createdAt"] = now
	}
	b["updatedAt"] = now
	b["version"] = rev
	for k, v := range fields {
		if v < 0 {
			fields[k] = rev
		}
	}
	if b["entityType"] == "task" {
		taskEvents(tx, b)
	}
	body := enc(b)
	exec(tx, "insert into entities values(?,?,?,?,?,?,?) on conflict(id) do update set list=excluded.list,body=excluded.body,fields=excluded.fields,revision=excluded.revision", b["id"], b["listId"], b["entityType"], private, body, enc(fields), rev)
	exec(tx, "insert into changes values(?,?,?,?,?,unixepoch())", rev, b["id"], b["listId"], private, body)
}
func role(tx *sql.Tx, user string, list any) string {
	var role string
	e := tx.QueryRow("select role from members where user=? and list=?", user, list).Scan(&role)
	if e != sql.ErrNoRows {
		check(e)
	}
	return role
}
func str(v any) string     { s, _ := v.(string); return s }
func validDate(v any) bool { _, e := time.Parse(time.DateOnly, str(v)); return e == nil }
func validate(b M) {
	require(strings.TrimSpace(str(b["title"])) != "" && len(str(b["title"])) <= 2048, 422, "title")
	for _, k := range []string{"notes", "icon", "color", "sortKey", "timeZone", "dueDate", "dueTime", "reminder", "myDayDate"} {
		if v := b[k]; v != nil {
			s, ok := v.(string)
			require(ok && len(s) <= 65536, 422, k)
		}
	}
	for _, k := range []string{"important", "completed", "doing", "notToDo"} {
		if b[k] != nil {
			_, ok := b[k].(bool)
			require(ok, 422, k)
		}
	}
	for _, k := range []string{"dueDate", "myDayDate"} {
		if b[k] != nil {
			require(validDate(b[k]), 422, k)
		}
	}
	if b["dueTime"] != nil {
		_, e := time.Parse("15:04", str(b["dueTime"]))
		_, z := time.LoadLocation(str(b["timeZone"]))
		require(e == nil && z == nil && str(b["timeZone"]) != "" && b["dueDate"] != nil, 422, "time")
	}
	for _, k := range []string{"group", "sequence", "recurrenceId", "taskId", "completedAt", "createdAt"} {
		if b[k] != nil {
			_, ok := b[k].(string)
			require(ok, 422, k)
		}
	}
	require(b["notToDo"] != true || b["completed"] != true, 422, "status")
	if v := b["steps"]; v != nil {
		steps, ok := v.([]any)
		require(ok && len(steps) <= 1000, 422, "steps")
		for _, step := range steps {
			m, ok := step.(M)
			require(ok && uuid.Validate(str(m["id"])) == nil && strings.TrimSpace(str(m["title"])) != "", 422, "step")
			_, ok = m["completed"].(bool)
			require(ok, 422, "step")
		}
	}
	if s := str(b["reminder"]); s != "" {
		_, e := time.Parse(time.RFC3339Nano, s)
		require(e == nil, 422, "reminder")
	}
	if b["recurrence"] != nil {
		var rule Rule
		checkRule := json.Unmarshal([]byte(enc(b["recurrence"])), &rule)
		require(checkRule == nil, 422, "recurrence")
		_, e := time.LoadLocation(rule.TimeZone)
		require(e == nil, 422, "zone")
		nextDate(str(b["dueDate"]), b["recurrence"], time.Now())
	}
}
func field(k string) string {
	switch k {
	case "dueDate", "dueTime", "timeZone", "recurrence":
		return "schedule"
	case "sortKey", "listId":
		return "position"
	}
	return k
}
func (a *App) mutate(u account, m Mutation) (result M) {
	defer func() {
		if e := recover(); e != nil {
			if f, ok := e.(failure); ok {
				result = M{"error": f.code, "status": f.status}
			} else {
				panic(e)
			}
		}
	}()
	require(uuid.Validate(m.MutationID) == nil && uuid.Validate(m.EntityID) == nil && m.DeviceID == u.Device, 400, "identity")
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	b := M{}
	fields := map[string]int{}
	var body, versions, private string
	var rev int
	e = tx.QueryRow("select body,fields,revision,private from entities where id=?", m.EntityID).Scan(&body, &versions, &rev, &private)
	hash := digest(enc(m))
	fresh := e == sql.ErrNoRows
	if fresh {
		require(m.Operation == "create" && m.BaseVersion == 0, 409, "missing")
		b = M{"id": m.EntityID, "entityType": m.EntityType, "listId": str(m.Patch["listId"])}
		switch m.EntityType {
		case "list":
			b["listId"] = m.EntityID
			exec(tx, "insert into members values(?,?,'owner')", m.EntityID, u.ID)
		case "task":
			b["completed"] = false
			b["important"] = false
		case "tag":
		case "personal":
			private = u.ID
		default:
			panic(failure{422, "kind"})
		}
	} else {
		check(e)
		check(json.Unmarshal([]byte(body), &b))
		check(json.Unmarshal([]byte(versions), &fields))
		if m.EntityType == "list" && b["entityType"] == "tag" && b["legacyList"] == true && b["listId"] == u.Inbox {
			m.EntityType = "tag"
		}
		require(b["entityType"] == m.EntityType && (private == "" || private == u.ID), 403, "denied")
	}
	if fresh && (m.EntityType == "task" || m.EntityType == "personal") && legacyTag(tx, u, str(b["listId"])) {
		if m.EntityType == "task" {
			b["tagIds"] = []any{b["listId"]}
		}
		b["listId"] = u.Inbox
	}
	list := str(b["listId"])
	r := role(tx, u.ID, list)
	require(r != "" && (private != "" || r != "viewer") && (m.EntityType != "list" || r == "owner"), 403, "denied")
	var previous, receipt string
	e = tx.QueryRow("select digest,result from receipts where user=? and mutation=?", u.ID, m.MutationID).Scan(&previous, &receipt)
	if e == nil {
		require(previous == hash, 409, "mutation_reused")
		check(json.Unmarshal([]byte(receipt), &result))
		return
	}
	if e != sql.ErrNoRows {
		check(e)
	}
	require(m.BaseVersion >= 0 && m.BaseVersion <= rev, 409, "version")
	require(fresh || m.Operation != "create", 409, "exists")
	if m.EntityType != "list" {
		var active int
		check(tx.QueryRow("select count(*) from entities where id=? and kind='list' and json_extract(body,'$.deletedAt') is null", list).Scan(&active))
		require(active == 1, 409, "list_deleted")
	}
	deleted := b["deletedAt"] != nil
	require(!deleted || m.Operation == "restore" || m.Operation == "delete", 409, "deleted")
	conflict := M{}
	dirty := fresh
	switch m.Operation {
	case "create", "patch", "reorder", "move":
		if m.EntityType == "task" && (m.Patch["addTags"] != nil || m.Patch["removeTags"] != nil) {
			changeTags(b, m.Patch["addTags"], m.Patch["removeTags"])
			fields["tagIds"] = -1
			dirty = true
		}
		for k, v := range m.Patch {
			if m.EntityType == "task" && (k == "addTags" || k == "removeTags") {
				continue
			}
			if k == "listId" && fresh {
				continue
			}
			allowed := " title sortKey color icon group "
			if m.EntityType == "task" {
				allowed = " title sortKey notes dueDate dueTime timeZone important recurrence steps listId tagIds notToDo "
			}
			if private != "" {
				allowed = " title taskId myDayDate reminder doing "
			}
			require(k != "" && !strings.Contains(k, " ") && strings.Contains(allowed, " "+k+" "), 422, "field")
			if k == "steps" && !fresh {
				old := map[string]any{}
				for _, step := range tagOwners(b)[1:] {
					old[str(step["id"])] = step["tagIds"]
				}
				for _, step := range tagOwners(M{"steps": v})[1:] {
					if tags := old[str(step["id"])]; tags != nil && step["tagIds"] == nil {
						step["tagIds"] = tags
					}
				}
			}
			if enc(b[k]) == enc(v) {
				continue
			}
			f := field(k)
			if fields[f] > m.BaseVersion {
				conflict[k] = v
				continue
			}
			if k == "listId" && legacyTag(tx, u, str(v)) {
				if list != u.Inbox {
					conflict[k] = v
					continue
				}
				changeTags(b, []any{v}, nil)
				fields["tagIds"] = -1
				dirty = true
				continue
			}
			if k == "listId" {
				target := role(tx, u.ID, str(v))
				require(target == "owner" || target == "editor", 403, "target")
				var active int
				check(tx.QueryRow("select count(*) from entities where id=? and kind='list' and json_extract(body,'$.deletedAt') is null", v).Scan(&active))
				require(active == 1, 409, "list_deleted")
				exec(tx, "delete from changes where id in(select id from entities where kind='personal' and json_extract(body,'$.taskId')=?)", m.EntityID)
				exec(tx, "delete from entities where kind='personal' and json_extract(body,'$.taskId')=? and private not in(select user from members where list=?)", m.EntityID, v)
				exec(tx, "update entities set list=?,body=json_set(body,'$.listId',?) where kind='personal' and json_extract(body,'$.taskId')=?", v, v, m.EntityID)
				exec(tx, "update users set generation=generation+1 where id in (select user from members where list=? or list=?)", list, v)
				exec(tx, "delete from changes where id=?", m.EntityID)
			}
			fields[f] = -1
			b[k] = v
			dirty = true
		}
	case "delete", "restore":
		require(b["inbox"] != true, 403, "inbox")
		if m.Operation == "restore" {
			require(deleted && rev == m.BaseVersion, 409, "version")
			b["deletedAt"] = nil
			for k := range b {
				fields[field(k)] = -1
			}
			dirty = true
		} else if !deleted {
			if m.EntityType == "tag" {
				unlinkTag(tx, b)
			}
			b["deletedAt"] = time.Now().UTC().Format(time.RFC3339Nano)
			dirty = true
		}
	case "advance":
		require(m.EntityType == "task" && len(m.Patch) == 0 && b["recurrence"] != nil, 422, "recurrence")
		require(b["notToDo"] != true, 409, "status")
		if b["completed"] != true {
			advance(tx, b, time.Now().UTC())
		}
	case "complete", "reopen":
		require(m.EntityType == "task", 422, "kind")
		require(b["notToDo"] != true, 409, "status")
		done := m.Operation == "complete"
		if b["completed"] != done {
			require(fields["completed"] <= m.BaseVersion, 409, "completed")
			b["completed"] = done
			b["completedAt"] = nil
			fields["completed"] = -1
			dirty = true
			if done {
				now := time.Now().UTC()
				if t, e := time.Parse(time.RFC3339Nano, str(m.Patch["completedAt"])); e == nil {
					now = t.UTC()
				}
				b["completedAt"] = now.Format(time.RFC3339Nano)
				if b["recurrence"] != nil {
					advance(tx, b, now)
				}
			}
		}
	default:
		panic(failure{422, "operation"})
	}
	if dirty {
		if b["recurrence"] != nil && b["recurrenceId"] == nil {
			b["recurrenceId"] = b["id"]
			b["sequence"] = "0"
			b["occurrenceKey"] = str(b["id"]) + "/0"
		}
		if private != "" {
			task := str(b["taskId"])
			require(uuid.Validate(task) == nil && uuid.NewSHA1(uuid.MustParse(task), []byte(u.ID)).String() == m.EntityID, 422, "personal")
			var n int
			check(tx.QueryRow("select count(*) from entities where kind='task' and list=? and id=?", list, task).Scan(&n))
			require(n == 1, 422, "task")
			if b["doing"] == true {
				check(tx.QueryRow("select count(*) from entities where id=? and (json_extract(body,'$.completed') or json_extract(body,'$.notToDo'))", task).Scan(&n))
				require(n == 0, 409, "status")
			}
		}
		if b["entityType"] == "task" && list != str(b["listId"]) {
			for _, o := range tagOwners(b) {
				delete(o, "tagIds")
			}
		}
		validate(b)
		if m.EntityType == "task" && (b["notToDo"] == true || b["completed"] == true) {
			clearDoing(tx, m.EntityID)
		}
		if b["deletedAt"] == nil {
			checkTags(tx, b)
		}
		save(tx, b, fields, private)
	}
	result = M{"entity": b, "conflicts": conflict}
	exec(tx, "insert into receipts values(?,?,?,?)", u.ID, m.MutationID, hash, enc(result))
	check(tx.Commit())
	return
}
func (a *App) pull(w http.ResponseWriter, r *http.Request, u account) {
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	var epoch string
	var floor, high, g int
	check(tx.QueryRow("select (select v from settings where k='epoch'),(select v from settings where k='floor'),(select v from settings where k='revision'),generation from users where id=?", u.ID).Scan(&epoch, &floor, &high, &g))
	prefix := fmt.Sprintf("%s.%s.%d.", epoch, u.ID, g)
	args := []any{u.ID, u.ID}
	q := "select body,revision from entities where list in(select list from members where user=?) and private in('',?)"
	snapshot := strings.HasSuffix(r.URL.Path, "snapshot")
	if !snapshot {
		cursor := r.URL.Query().Get("cursor")
		var since, bound int
		_, err := fmt.Sscanf(strings.TrimPrefix(cursor, prefix), "%d.%d", &since, &bound)
		require(strings.HasPrefix(cursor, prefix) && err == nil && since >= floor && since <= high && bound <= high, 410, "resync_required")
		if bound > since {
			high = bound
		}
		q = "select body,revision from changes where list in(select list from members where user=?) and private in('',?) and revision>? and revision<=? order by revision limit 501"
		args = append(args, since, high)
	}
	rows, e := tx.Query(q, args...)
	check(e)
	defer rows.Close()
	entries := []json.RawMessage{}
	last := high
	more := false
	for rows.Next() {
		if !snapshot && len(entries) == 500 {
			more = true
			break
		}
		var body string
		check(rows.Scan(&body, &last))
		entries = append(entries, visibleBody(body, u))
	}
	check(rows.Err())
	if !more {
		last = high
	}
	check(rows.Close())
	check(tx.Commit())
	reply(w, M{"changes": entries, "cursor": fmt.Sprintf("%s%d.%d", prefix, last, high), "more": more})
}

func (a *App) Compact(days int) error {
	tx, e := a.DB.Begin()
	if e != nil {
		return e
	}
	defer tx.Rollback()
	if _, e = tx.Exec("update settings set v=coalesce((select max(revision) from changes where recorded<=unixepoch()-?),v) where k='floor'", days*86400); e != nil {
		return e
	}
	if _, e = tx.Exec("delete from changes where revision<=(select cast(v as integer) from settings where k='floor')"); e != nil {
		return e
	}
	return tx.Commit()
}
func (a *App) list(w http.ResponseWriter, r *http.Request, u account, path string) {
	kind := strings.TrimSuffix(path, "s")
	rows, e := a.DB.Query("select body from entities where kind=? and list in(select list from members where user=?) and private='' and id>? and json_extract(body,'$.deletedAt') is null order by id limit 500", kind, u.ID, r.URL.Query().Get("after"))
	check(e)
	defer rows.Close()
	out := []json.RawMessage{}
	for rows.Next() {
		var body string
		check(rows.Scan(&body))
		out = append(out, visibleBody(body, u))
	}
	check(rows.Err())
	reply(w, out)
}

// A shared inbox is an ordinary list for every recipient.
func visibleBody(body string, u account) json.RawMessage {
	if strings.Contains(body, `"inbox":true`) {
		var item M
		check(json.Unmarshal([]byte(body), &item))
		if item["id"] != u.Inbox {
			delete(item, "inbox")
			data, err := json.Marshal(item)
			check(err)
			return data
		}
	}
	return json.RawMessage(body)
}
