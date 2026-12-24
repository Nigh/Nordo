package nordo

import (
	"encoding/json"
	"github.com/google/uuid"
	"testing"
)

func TestTagUpgradeAndRemoval(t *testing.T) {
	dir := t.TempDir()
	a, e := Open(dir, "")
	check(e)
	u := account{ID: uuid.NewString(), Device: uuid.NewString()}
	_, e = a.DB.Exec("insert into users(id,name,hash) values(?,?,'test');", u.ID, "tester")
	check(e)
	mutate := func(id, kind, op string, rev int, p M) M {
		r := a.mutate(u, Mutation{uuid.NewString(), u.Device, id, kind, op, rev, p})
		if r["error"] != nil {
			t.Fatal(op, r["error"])
		}
		return r["entity"].(M)
	}
	list, task := uuid.NewString(), uuid.NewString()
	u.Inbox = uuid.NewString()
	mutate(u.Inbox, "list", "create", 0, M{"title": "Inbox"})
	_, e = a.DB.Exec("update users set inbox=?", u.Inbox)
	check(e)
	_, e = a.DB.Exec("update entities set body=json_set(body,'$.inbox',json('true')) where id=?", u.Inbox)
	check(e)
	protected := uuid.NewString()
	mutate(protected, "list", "create", 0, M{"title": "protected"})
	_, e = a.DB.Exec("insert into invites values('test',?,'viewer',unixepoch()+600)", protected)
	check(e)
	mutate(list, "list", "create", 0, M{"title": "legacy"})
	original := mutate(task, "task", "create", 0, M{"listId": list, "title": "test"})
	_, e = a.DB.Exec("delete from settings where k='tagVersion'")
	check(e)
	check(a.DB.Close())
	a, e = Open(dir, "")
	check(e)
	defer a.DB.Close()
	var legacy string
	check(a.DB.QueryRow("select id from entities where kind='tag' and list=?", u.Inbox).Scan(&legacy))
	if legacy != list {
		t.Fatal("private list not converted")
	}
	renamed := mutate(legacy, "list", "patch", original["version"].(int)-1, M{"title": "offline rename"})
	if renamed["title"] != "offline rename" {
		t.Fatal("queued rename lost")
	}
	queued := mutate(uuid.NewString(), "task", "create", 0, M{"listId": list, "title": "pending"})
	if queued["listId"] != u.Inbox || !tagSet(queued["tagIds"])[list] {
		t.Fatal("offline migration")
	}
	var count int
	check(a.DB.QueryRow("select count(*) from entities where list=? and kind in ('list','tag')", protected).Scan(&count))
	if count != 2 {
		t.Fatal("invited space was merged")
	}
	list = u.Inbox
	rev := original["version"].(int)
	for i := 0; i < 2; i++ {
		id := uuid.NewString()
		mutate(id, "tag", "create", 0, M{"title": id, "listId": list})
		mutate(task, "task", "patch", rev, M{"addTags": []any{id}})
	}
	updated := mutate(task, "task", "patch", rev, M{"steps": []any{M{"id": uuid.NewString(), "title": "child", "completed": false, "tagIds": []any{legacy}}}})
	if len(tagSet(updated["tagIds"])) != 3 {
		t.Fatal("lost concurrent tags")
	}
	mutate(legacy, "tag", "delete", 0, nil)
	var raw string
	check(a.DB.QueryRow("select body from entities where id=?", task).Scan(&raw))
	var got M
	check(json.Unmarshal([]byte(raw), &got))
	owners := tagOwners(got)
	if got["deletedAt"] != nil || len(owners) != 2 || len(tagSet(got["tagIds"])) != 2 || len(tagSet(owners[1]["tagIds"])) != 0 {
		t.Fatal("unlink")
	}
	other := uuid.NewString()
	mutate(other, "list", "create", 0, M{"title": "other"})
	bad := a.mutate(u, Mutation{uuid.NewString(), u.Device, uuid.NewString(), "task", "create", 0, M{"listId": other, "title": "bad", "tagIds": got["tagIds"]}})
	if bad["error"] != "tag" {
		t.Fatal("cross-space tag accepted")
	}
	pid := uuid.NewSHA1(uuid.MustParse(task), []byte(u.ID)).String()
	mutate(pid, "personal", "create", 0, M{"title": "personal", "listId": list, "taskId": task, "doing": true})
	mutate(task, "task", "patch", rev, M{"notToDo": true})
	if a.mutate(u, Mutation{uuid.NewString(), u.Device, task, "task", "complete", rev, nil})["error"] != "status" {
		t.Fatal("not-to-do completed")
	}
	var doing int
	check(a.DB.QueryRow("select json_extract(body,'$.doing') from entities where id=?", pid).Scan(&doing))
	if doing != 0 {
		t.Fatal("doing was retained")
	}
}
