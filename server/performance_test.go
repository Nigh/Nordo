package nordo

import (
	"encoding/json"
	"fmt"
	"github.com/google/uuid"
	"net/http/httptest"
	"testing"
)

func populated(t testing.TB) (*App, account) {
	t.Helper()
	a, e := Open(t.TempDir(), "")
	check(e)
	t.Cleanup(func() { a.DB.Close() })
	u := account{ID: uuid.NewString(), Device: uuid.NewString()}
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	exec(tx, "insert into users(id,name,hash) values(?,?,?)", u.ID, "bench", "unused")
	for i := range 100 {
		list := uuid.NewString()
		u.Inbox = list
		exec(tx, "insert into members values(?,?,'owner')", list, u.ID)
		save(tx, M{"id": list, "listId": list, "entityType": "list", "title": fmt.Sprint(i)}, map[string]int{}, "")
		for j := range 100 {
			save(tx, M{"id": uuid.NewString(), "listId": list, "title": fmt.Sprintf("任务 %d %d", i, j), "entityType": "task", "important": j%3 == 0, "completed": j%5 == 0, "steps": []M{{"title": "First", "id": uuid.NewString(), "completed": true}, {"title": "最后", "id": uuid.NewString(), "completed": false}}}, map[string]int{}, "")
		}
	}
	check(tx.Commit())
	return a, u
}
func TestPagination(t *testing.T) {
	a, u := populated(t)
	var epoch string
	check(a.DB.QueryRow("select v from settings where k='epoch'").Scan(&epoch))
	cursor := epoch + "." + u.ID + ".0.0.0"
	seen := map[string]bool{}
	for i := 0; ; i++ {
		r := httptest.NewRequest("GET", "/api/v1/sync/pull?cursor="+cursor, nil)
		w := httptest.NewRecorder()
		a.pull(w, r, u)
		var page struct {
			Cursor  string
			More    bool
			Changes []M
		}
		check(json.Unmarshal(w.Body.Bytes(), &page))
		if len(page.Changes) > 500 || page.Cursor == cursor {
			t.Fatal("pagination")
		}
		for _, c := range page.Changes {
			if seen[str(c["id"])] {
				t.Fatal("duplicate")
			}
			seen[str(c["id"])] = true
		}
		cursor = page.Cursor
		if !page.More {
			break
		}
		if i == 0 {
			a.mutate(u, Mutation{uuid.NewString(), u.Device, uuid.NewString(), "task", "create", 0, M{"listId": u.Inbox, "title": "later"}})
		}
	}
	if len(seen) != 10100 {
		t.Fatal(len(seen))
	}
}
func BenchmarkNordo(b *testing.B) {
	a, u := populated(b)
	b.Run("List100", func(b *testing.B) {
		for b.Loop() {
			rows, e := a.DB.Query("select body from entities where list=? and kind='task' order by revision", u.Inbox)
			check(e)
			for rows.Next() {
				var body string
				check(rows.Scan(&body))
			}
			check(rows.Err())
			rows.Close()
		}
	})
	b.Run("Snapshot", func(b *testing.B) {
		for b.Loop() {
			w := httptest.NewRecorder()
			a.pull(w, httptest.NewRequest("GET", "/api/v1/sync/snapshot", nil), u)
			b.SetBytes(int64(w.Body.Len()))
		}
	})
	b.Run("Push100", func(b *testing.B) {
		for b.Loop() {
			for range 100 {
				result := a.mutate(u, Mutation{uuid.NewString(), u.Device, uuid.NewString(), "task", "create", 0, M{"listId": u.Inbox, "title": "test"}})
				if result["error"] != nil {
					b.Fatal(result)
				}
			}
		}
	})
}
