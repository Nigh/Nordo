package nordo

import (
	"context"
	"encoding/json"
	"github.com/google/uuid"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func TestHooksAndLogin(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	call := func(method, path, key string, body any, status int) M {
		r := httptest.NewRequest(method, "/api/v1/"+path, strings.NewReader(enc(body)))
		if path != "webhooks/tasks" {
			r.Header.Set("X-Nordo", "1")
		} else {
			r.Header.Set("Idempotency-Key", "one")
		}
		r.Header.Set("Authorization", "Bearer "+key)
		r.Header.Set("X-Nordo-Client", "android")
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("%s %s: %d", method, path, w.Code)
		}
		var res M
		check(json.Unmarshal(w.Body.Bytes(), &res))
		return res
	}
	data, e := a.SetupToken()
	check(e)
	key := str(call("POST", "setup", "", M{"username": "alice", "password": "long password", "token": string(data)}, 200)["token"])
	u, e := a.session(key)
	check(e)
	incoming := call("POST", "webhooks", key, M{"direction": "in", "listId": u.Inbox}, 200)
	raw, e := os.ReadFile("../spec/fixtures/webhook.json")
	check(e)
	var task M
	check(json.Unmarshal(raw, &task))
	task["dueDate"] = "2026-01-01"
	a.Registration = "true"
	other := str(call("POST", "auth/register", "", M{"username": "other", "password": "long password"}, 200)["token"])
	member, err := a.session(other)
	check(err)
	call("POST", "webhooks", other, M{"direction": "in", "listId": u.Inbox}, 403)
	call("DELETE", "webhooks/"+str(incoming["id"]), other, nil, 404)
	_, err = a.DB.Exec("insert into members values(?,?,'editor')", u.Inbox, member.ID)
	check(err)
	shared := call("POST", "webhooks", other, M{"direction": "in", "listId": u.Inbox}, 200)
	call("POST", "webhooks", other, M{"direction": "out", "listId": u.Inbox, "url": "https://example.org", "events": events}, 403)
	_, err = a.DB.Exec("delete from members where list=? and user=?", u.Inbox, member.ID)
	check(err)
	call("POST", "webhooks/tasks", str(shared["token"]), task, 401)
	var secret string
	sent := 0
	target := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer "+secret {
			t.Error("missing token")
		}
		var payload M
		check(json.NewDecoder(r.Body).Decode(&payload))
		if payload["task"].(M)["reminder"] != nil {
			t.Error("private field")
		}
		sent++
		if sent == 1 {
			w.WriteHeader(503)
		}
	}))
	defer target.Close()
	out := M{"direction": "out", "url": target.URL, "events": events, "listId": u.Inbox}
	call("POST", "webhooks", key, out, 422)
	out["url"] = "https://example.org"
	sub := call("POST", "webhooks", key, out, 200)
	secret = str(sub["token"])
	_, e = a.DB.Exec("update hooks set url=? where id=?", target.URL, sub["id"])
	check(e)
	call("POST", "webhooks/tasks", secret, task, 401)
	tok := str(incoming["token"])
	id := call("POST", "webhooks/tasks", tok, task, 201)["id"]
	if call("POST", "webhooks/tasks", tok, task, 201)["id"] != id {
		t.Fatal("replayed")
	}
	call("POST", "webhooks/tasks", tok, M{"title": "different"}, 409)
	a.schedules(time.Date(2027, 1, 1, 0, 0, 0, 0, time.UTC))
	a.schedules(time.Date(2027, 1, 1, 0, 0, 0, 0, time.UTC))
	check(a.DB.Close())
	a, e = Open(a.Dir, "")
	check(e)
	defer a.DB.Close()
	for i := 0; i < 4; i++ {
		if !a.deliver(context.Background(), target.Client()) {
			t.Fatal("missing delivery")
		}
		_, e = a.DB.Exec("update deliveries set next=0 where status='retry'")
		check(e)
	}
	if sent != 4 || a.deliver(context.Background(), target.Client()) {
		t.Fatal("duplicate delivery")
	}
	var count int
	check(a.DB.QueryRow("select count(distinct event) from deliveries where status='sent' and event in ('task.created','task.reminder','task.overdue')").Scan(&count))
	if count != 3 {
		t.Fatal("scheduled events missing")
	}
	call("POST", "webhooks/"+str(incoming["id"])+"/rotate", key, M{}, 200)
	call("POST", "webhooks/tasks", tok, task, 401)
	task["id"] = uuid.NewString()
	task["entityType"] = "task"
	task["listId"] = u.Inbox
	ar := Archive{"nordo", 1, []M{task}}
	for _, path := range []string{"import/preview?mode=login", "import?mode=login"} {
		if call("POST", path, key, ar, 200)["added"] != float64(0) {
			t.Fatal("duplicate task")
		}
	}
	var version int
	check(a.DB.QueryRow("select revision from entities where id=?", id).Scan(&version))
	for _, op := range []string{"complete", "reopen", "delete"} {
		result := a.mutate(u, Mutation{uuid.NewString(), u.Device, str(id), "task", op, version, M{}})
		if result["error"] != nil {
			t.Fatal(op)
		}
		version = result["entity"].(M)["version"].(int)
	}
	var names string
	check(a.DB.QueryRow("select group_concat(event,',' order by rowid) from deliveries where status='pending'").Scan(&names))
	if names != "task.completed,task.reopened,task.deleted" {
		t.Fatal(names)
	}
	if call("POST", "import?mode=login", key, ar, 200)["added"] != float64(0) {
		t.Fatal("resurrected task")
	}
	task["id"] = uuid.NewString()
	task["notes"] = "different"
	if call("POST", "import?mode=login", key, ar, 200)["added"] != float64(2) {
		t.Fatal("distinct task lost")
	}
	if call("POST", "import?mode=login", key, ar, 200)["added"] != float64(0) {
		t.Fatal("repeat import")
	}
	call("PATCH", "webhooks/"+str(sub["id"]), key, M{"enabled": false}, 200)
	if a.deliver(context.Background(), target.Client()) {
		t.Fatal("disabled hook")
	}
	backup, err := a.Backup()
	check(err)
	call("DELETE", "webhooks/"+str(sub["id"]), key, nil, 200)
	check(a.Restore(backup))
	var n int
	check(a.DB.QueryRow("select count(*) from hooks where not enabled").Scan(&n))
	if n != 2 {
		t.Fatal("restore must disable subscriptions")
	}
}

func TestLoginEquality(t *testing.T) {
	a := M{"title": "Repeat", "dueDate": "2026-12-23", "steps": []any{M{"id": "a", "title": "First", "completed": false}}, "recurrence": M{"frequency": "daily", "timeZone": "UTC"}}
	b := M{"title": "Repeat", "dueDate": "2026-12-23", "steps": []any{M{"id": "b", "title": "First", "completed": false}}, "recurrence": M{"frequency": "daily", "interval": 1, "monthDay": 23, "basis": "scheduled", "timeZone": "UTC", "weekdays": []int{}}}
	key := taskKey("list", a, M{"reminder": "2026-12-23T08:00:00+08:00"})
	p := M{"reminder": "2026-12-23T00:00:00Z"}
	if key != taskKey("list", b, p) || key == taskKey("other", b, p) || key == taskKey("list", b, nil) {
		t.Fatal("task equality")
	}
	b["steps"].([]any)[0].(M)["completed"] = true
	if key == taskKey("list", b, p) {
		t.Fatal("distinct step")
	}
}
