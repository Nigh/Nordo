package nordo

import (
	"database/sql"
	"encoding/json"
	"github.com/google/uuid"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestRecurrence(t *testing.T) {
	var fs []struct {
		Date, Next string
		Rule
	}
	raw, e := os.ReadFile("../spec/fixtures/recurrence.json")
	check(e)
	check(json.Unmarshal(raw, &fs))
	if len(fs) < 6 {
		t.Fatal("missing fixtures")
	}
	for _, f := range fs {
		if got := nextDate(f.Date, f.Rule, time.Unix(0, 0)); got != f.Next {
			t.Errorf("%+v: %s", f, got)
		}
	}
}
func TestSync(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	req := func(path string, b M, key string, status int) M {
		method := "POST"
		if b == nil {
			method = "GET"
		}
		r := httptest.NewRequest(method, "/api/v1/"+path, strings.NewReader(enc(b)))
		r.Header.Set("X-Nordo", "1")
		r.Header.Set("X-Nordo-Client", "android")
		r.Header.Set("Authorization", "Bearer "+key)
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("%s %d %s", path, w.Code, w.Body.String())
		}
		var out M
		check(json.Unmarshal(w.Body.Bytes(), &out))
		return out
	}
	data, e := os.ReadFile(a.setupPath())
	check(e)
	creds := M{"username": "alice", "password": "long password", "token": string(data)}
	key := str(req("setup", creds, "", 200)["token"])
	req("setup", creds, "", 403)
	req("auth/login", M{"username": "alice", "password": "wrong password"}, "", 401)
	u, e := a.session(key)
	check(e)
	id := uuid.NewString()
	send := func(op string, v int, p M) M {
		return a.mutate(u, Mutation{uuid.NewString(), u.Device, id, "task", op, v, p})
	}
	b := send("create", 0, M{"listId": u.Inbox, "title": "work", "dueDate": "2026-01-01", "recurrence": M{"frequency": "daily"}})
	v := b["entity"].(M)["version"].(int)
	send("patch", v, M{"notes": "one"})
	if len(send("patch", v, M{"notes": "two"})["conflicts"].(M)) != 1 {
		t.Fatal("conflict")
	}
	if len(send("patch", v, M{"important": true})["conflicts"].(M)) != 0 {
		t.Fatal("merge")
	}
	m := Mutation{uuid.NewString(), u.Device, id, "task", "complete", v, M{}}
	var wg sync.WaitGroup
	for i := 0; i < 10; i++ {
		wg.Go(func() {
			if r := a.mutate(u, m); r["error"] != nil {
				t.Error(r)
			}
		})
		wg.Go(func() {
			if r := send("complete", v, nil); r["error"] != nil {
				t.Error(r)
			}
		})
	}
	wg.Wait()
	snap := req("sync/snapshot", nil, key, 200)
	if len(snap["changes"].([]any)) != 3 {
		t.Fatal(snap)
	}
	send("delete", v, nil)
	if send("patch", v, M{"title": "old"})["error"] != "deleted" {
		t.Fatal("resurrection")
	}
	if len(req("sync/pull?cursor="+str(snap["cursor"]), nil, key, 200)["changes"].([]any)) != 1 {
		t.Fatal("incremental")
	}
	invite := req("invite", M{}, key, 200)
	creds["username"] = "bob"
	creds["token"] = invite["token"]
	other := str(req("auth/register", creds, "", 200)["token"])
	bob, e := a.session(other)
	check(e)
	m.DeviceID = bob.Device
	if a.mutate(bob, m)["status"] != 403 {
		t.Fatal("unauthorized")
	}
	invite = req("invite", M{"listId": u.Inbox, "role": "viewer"}, key, 200)
	req("accept", M{"token": invite["token"]}, other, 200)
	state := req("sync/state", nil, other, 200)
	if state["advanceVersion"] != float64(1) || state["roles"].(M)[u.Inbox] != "viewer" || state["roles"].(M)[bob.Inbox] != "owner" {
		t.Fatal("incorrect sync capabilities")
	}
	if a.mutate(bob, Mutation{uuid.NewString(), bob.Device, id, "task", "advance", v, M{}})["status"] != 403 {
		t.Fatal("viewer advanced a series")
	}
	old := req("sync/snapshot", nil, other, 200)
	for _, items := range []any{old["changes"], req("export", nil, other, 200)["items"]} {
		inboxes := 0
		for _, change := range items.([]any) {
			item := change.(map[string]any)
			if item["inbox"] == true {
				inboxes++
				if item["id"] != bob.Inbox {
					t.Fatal("shared list replaced personal inbox")
				}
			}
		}
		if inboxes != 1 {
			t.Fatal("expected one personal inbox")
		}
	}
	if len(old["changes"].([]any)) != 4 || a.mutate(bob, m)["status"] != 403 {
		t.Fatal("viewer")
	}
	req("member", M{"listId": u.Inbox, "userId": bob.ID}, key, 200)
	req("sync/pull?cursor="+str(old["cursor"]), nil, other, 410)
	if len(req("sync/snapshot", nil, other, 200)["changes"].([]any)) != 1 {
		t.Fatal("revoked")
	}
}
func TestScheduledHistory(t *testing.T) {
	var fixture struct {
		ScheduledHistory struct {
			First, Today, Complete, ActiveToday string
			Overdue                            []string
		}
	}
	raw, e := os.ReadFile("../spec/fixtures/contract.json")
	check(e)
	check(json.Unmarshal(raw, &fixture))
	f := fixture.ScheduledHistory
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	u := account{ID: uuid.NewString(), Device: uuid.NewString(), Inbox: uuid.NewString()}
	_, e = a.DB.Exec("insert into users(id,name,hash) values(?,'tester','x')", u.ID)
	check(e)
	send := func(id, kind, op string, patch M) M {
		r := a.mutate(u, Mutation{uuid.NewString(), u.Device, id, kind, op, 0, patch})
		if r["error"] != nil {
			t.Fatal(op, r["error"])
		}
		return r["entity"].(M)
	}
	send(u.Inbox, "list", "create", M{"title": "Inbox"})
	// Keep fixture dates relative to the server clock.
	today, e := time.Parse(time.DateOnly, f.Today)
	check(e)
	now := time.Now().UTC()
	shift := func(s string) string {
		d, err := time.Parse(time.DateOnly, s)
		check(err)
		return now.Add(d.Sub(today)).Format(time.DateOnly)
	}
	root := uuid.New()
	send(root.String(), "task", "create", M{"listId": u.Inbox, "title": "daily", "dueDate": shift(f.First), "recurrence": M{"frequency": "daily", "timeZone": "UTC"}})
	send(uuid.NewSHA1(root, []byte(u.ID)).String(), "personal", "create", M{"listId": u.Inbox, "taskId": root.String(), "title": "personal", "reminder": shift(f.First) + "T08:00:00Z"})
	child := func(seq string) string { return uuid.NewSHA1(root, []byte(seq)).String() }
	for _, id := range []string{root.String(), root.String(), child("1"), child("2")} {
		if send(id, "task", "advance", M{})["completed"] != false {
			t.Fatal("advancing completed the parent")
		}
	}
	if r := a.mutate(u, Mutation{uuid.NewString(), u.Device, child("3"), "task", "advance", 0, M{}}); r["status"] != 422 {
		t.Fatal("advanced into the future")
	}
	if b := send(child("1"), "task", "complete", M{}); b["dueDate"] != shift(f.Complete) || b["completedAt"] == nil {
		t.Fatal("wrong date completed")
	}
	var dates, reminder string
	check(a.DB.QueryRow(`select group_concat(json_extract(body,'$.dueDate'),',' order by json_extract(body,'$.dueDate'))
		from entities where kind='task' and not json_extract(body,'$.completed')`).Scan(&dates))
	if dates != strings.Join([]string{shift(f.Overdue[0]), shift(f.Overdue[1]), shift(f.ActiveToday)}, ",") {
		t.Fatal("completion changed other occurrences", dates)
	}
	check(a.DB.QueryRow("select json_extract(body,'$.reminder') from entities where kind='personal' and json_extract(body,'$.taskId')=?", child("3")).Scan(&reminder))
	if reminder != shift(f.Today)+"T08:00:00Z" {
		t.Fatal("reminder did not follow the schedule")
	}
}
func TestBackup(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	file, e := a.Backup()
	check(e)
	var before, after string
	check(a.DB.QueryRow("select v from settings where k='epoch'").Scan(&before))
	_, e = a.DB.Exec("update settings set v='true' where k='registration'")
	check(e)
	check(a.Restore(file))
	check(a.DB.QueryRow("select v from settings where k='epoch'").Scan(&after))
	if before == after {
		t.Fatal("stale epoch")
	}
	var restored string
	check(a.DB.QueryRow("select v from settings where k='registration'").Scan(&restored))
	if restored != "false" {
		t.Fatal("restore")
	}
}
func TestImport(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	u := account{ID: uuid.NewString(), Inbox: uuid.NewString()}
	_, e = a.DB.Exec("insert into users(id,name,hash) values(?,'example','x');", u.ID)
	check(e)
	_, e = a.DB.Exec("insert into members values(?,?,'owner')", u.Inbox, u.ID)
	check(e)
	run := func(preview bool) M {
		r := httptest.NewRequest("POST", "/", strings.NewReader("title,notes\nhello,world\n"))
		r.Header.Set("Content-Type", "text/csv")
		w := httptest.NewRecorder()
		a.importData(w, r, u, preview)
		var m M
		check(json.Unmarshal(w.Body.Bytes(), &m))
		return m
	}
	if run(true)["added"] != float64(1) || run(false)["added"] != float64(1) || run(false)["skipped"] != float64(1) {
		t.Fatal("preview or duplicate")
	}
}
func TestPrivateImport(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	u := account{ID: uuid.NewString(), Inbox: uuid.NewString()}
	_, e = a.DB.Exec("insert into users(id,name,hash) values(?,'owner','x')", u.ID)
	check(e)
	_, e = a.DB.Exec("insert into members values(?,?,'owner')", u.Inbox, u.ID)
	check(e)
	b := M{"id": uuid.NewString(), "title": "shared", "entityType": "task", "listId": u.Inbox, "myDayDate": "2026-01-01", "reminder": "2026-01-01T00:00:00Z"}
	r := httptest.NewRequest("POST", "/", strings.NewReader(enc(Archive{"nordo", 1, []M{b}})))
	a.importData(httptest.NewRecorder(), r, u, false)
	var n int
	check(a.DB.QueryRow("select count(*) from entities where private='' and (body like '%reminder%' or body like '%myDayDate%')").Scan(&n))
	if n != 0 {
		t.Fatal("shared personal data")
	}
	check(a.DB.QueryRow("select count(*) from entities where private=? and body like '%reminder%'", u.ID).Scan(&n))
	if n != 1 {
		t.Fatal("lost reminder")
	}
}
func TestForwarding(t *testing.T) {
	a := new(App)
	r := httptest.NewRequest("GET", "/", nil)
	r.RemoteAddr = "192.0.2.1:22"
	r.Header.Set("X-Forwarded-For", "10.0.0.2, 198.51.100.7")
	r.Header.Set("X-Forwarded-Proto", "https")
	if s, tls := a.client(r); s != "192.0.2.1" || tls {
		t.Fatal("untrusted")
	}
	a.Proxies, _ = TrustedProxies("192.0.2.1/32")
	if s, tls := a.client(r); s != "198.51.100.7" || !tls {
		t.Fatal("proxy chain")
	}
}
func TestUpgrade(t *testing.T) {
	dir := t.TempDir()
	db, e := sql.Open("sqlite", dir+"/nordo.db")
	check(e)
	_, e = db.Exec(schema + "insert into changes values(1,'a','l','','{}');update settings set v='1' where k='revision'")
	check(e)
	check(db.Close())
	a, e := Open(dir, "")
	check(e)
	defer a.DB.Close()
	var count int
	check(a.DB.QueryRow("select count(*) from changes where recorded is not null").Scan(&count))
	if count != 1 {
		t.Fatal("upgrade")
	}
	files, e := filepath.Glob(dir + "/backup-*.sqlite")
	check(e)
	if len(files) != 1 {
		t.Fatal("backup")
	}
	check(a.Compact(0))
	var floor int
	check(a.DB.QueryRow("select v from settings where k='floor'").Scan(&floor))
	if floor != 1 {
		t.Fatal("floor")
	}
	check(a.Restore(files[0]))
}
func TestContract(t *testing.T) {
	var data struct {
		ValidDates, InvalidDates, Order []string
		WallTimes                       []struct{ Wall, Zone, Instant string }
		Operations                      []struct {
			Operation       string
			Patch           M
			BaseVersion     int
			Conflict, Error string
		}
	}
	raw, e := os.ReadFile("../spec/fixtures/contract.json")
	check(e)
	check(json.Unmarshal(raw, &data))
	for _, d := range data.ValidDates {
		if !validDate(d) {
			t.Fatal(d)
		}
	}
	for _, d := range data.InvalidDates {
		if validDate(d) {
			t.Fatal(d)
		}
	}
	for _, v := range data.WallTimes {
		loc, e := time.LoadLocation(v.Zone)
		check(e)
		if wallTime(v.Wall, loc).UTC().Format(time.RFC3339) != v.Instant {
			t.Fatal(v)
		}
	}
	if !sort.StringsAreSorted(data.Order) {
		t.Fatal("order")
	}
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	u := account{ID: uuid.NewString(), Device: uuid.NewString(), Inbox: uuid.NewString()}
	_, e = a.DB.Exec("insert into users(id,name,hash) values(?,'x','x')", u.ID)
	check(e)
	_, e = a.DB.Exec("insert into members values(?,?,'owner')", u.Inbox, u.ID)
	check(e)
	_, e = a.DB.Exec("insert into entities values(?,?,'list','','{}','{}',0)", u.Inbox, u.Inbox)
	check(e)
	id := uuid.NewString()
	for _, op := range data.Operations {
		if op.Operation == "create" {
			op.Patch["listId"] = u.Inbox
		}
		r := a.mutate(u, Mutation{uuid.NewString(), u.Device, id, "task", op.Operation, op.BaseVersion, op.Patch})
		if str(r["error"]) != op.Error {
			t.Fatal(r)
		}
		if op.Error == "" {
			fields := r["conflicts"].(M)
			if op.Conflict != "" && fields[op.Conflict] == nil || op.Conflict == "" && len(fields) > 0 {
				t.Fatal(r)
			}
		}
	}
}
