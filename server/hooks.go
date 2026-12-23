package nordo

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"github.com/google/uuid"
)

var events = []string{"task.created", "task.updated", "task.completed", "task.reopened", "task.deleted", "task.reminder", "task.overdue"}

func (a *App) hookCipher(create bool) (cipher.AEAD, error) {
	path := filepath.Join(a.Dir, "webhook.key")
	key, err := os.ReadFile(path)
	if create && os.IsNotExist(err) {
		key = make([]byte, 32)
		rand.Read(key)
		f, e := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
		if e != nil {
			return nil, e
		}
		_, err = f.Write(key)
		if e = f.Close(); err == nil {
			err = e
		}
	}
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	return cipher.NewGCMWithRandomNonce(block)
}

func (a *App) newSecret(direction, id string, out M) string {
	t := token()
	out["token"] = t
	if direction == "in" {
		return digest(t)
	}
	c, err := a.hookCipher(true)
	check(err)
	return base64.StdEncoding.EncodeToString(c.Seal(nil, nil, []byte(t), []byte(id)))
}

func hookAccess(tx *sql.Tx, user, list, direction string) {
	r := role(tx, user, list)
	require(r == "owner" || (direction == "in" && r == "editor"), 403, "denied")
	var active int
	check(tx.QueryRow("select count(*) from entities where id=? and kind='list' and json_extract(body,'$.deletedAt') is null", list).Scan(&active))
	require(active == 1, 409, "list_deleted")
}

func (a *App) hooks(w http.ResponseWriter, r *http.Request, u account, path string) {
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	out := M{}
	id, action, _ := strings.Cut(strings.TrimPrefix(path, "webhooks/"), "/")
	var direction, list string
	if path == "webhooks" {
		id = ""
	} else {
		require(uuid.Validate(id) == nil, 404, "hook")
		require(tx.QueryRow("select direction,list from hooks where id=? and user=?", id, u.ID).Scan(&direction, &list) == nil, 404, "hook")
	}
	switch {
	case id == "" && r.Method == "GET":
		rows, e := tx.Query("select id,direction,list,url,events,enabled from hooks where user=? order by rowid desc", u.ID)
		check(e)
		defer rows.Close()
		items := []M{}
		for rows.Next() {
			var url, ev string
			var enabled bool
			check(rows.Scan(&id, &direction, &list, &url, &ev, &enabled))
			items = append(items, M{"id": id, "direction": direction, "listId": list, "url": url, "events": json.RawMessage(ev), "enabled": enabled})
		}
		check(rows.Err())
		out["items"] = items
	case id == "" && r.Method == "POST":
		var b struct {
			Direction, ListID, URL string
			Events                 []string
		}
		decode(r, &b)
		require(b.Direction == "in" || b.Direction == "out", 422, "direction")
		hookAccess(tx, u.ID, b.ListID, b.Direction)
		var n int
		check(tx.QueryRow("select count(*) from hooks where user=?", u.ID).Scan(&n))
		require(n < 100, 429, "limit")
		if b.Direction == "out" {
			target, err := url.Parse(b.URL)
			require(err == nil && len(b.URL) <= 2048 && target.Scheme == "https" && target.Hostname() != "" && target.User == nil && target.Fragment == "", 422, "url")
			if ip, e := netip.ParseAddr(target.Hostname()); e == nil {
				require(publicIP(ip), 422, "url")
			}
			require(len(b.Events) > 0 && len(b.Events) <= len(events), 422, "events")
			for _, ev := range b.Events {
				require(slices.Contains(events, ev), 422, "event")
			}
		} else {
			b.URL = ""
			b.Events = []string{}
		}
		id = uuid.NewString()
		out["id"] = id
		exec(tx, "insert into hooks(id,user,list,direction,url,events,secret) values(?,?,?,?,?,?,?)", id, u.ID, b.ListID, b.Direction, b.URL, enc(b.Events), a.newSecret(b.Direction, id, out))
	case action == "" && r.Method == "DELETE":
		exec(tx, "delete from hooks where id=?", id)
	case action == "" && r.Method == "PATCH":
		var b struct{ Enabled *bool }
		decode(r, &b)
		require(b.Enabled != nil, 422, "enabled")
		if *b.Enabled {
			hookAccess(tx, u.ID, list, direction)
		} else {
			exec(tx, "update deliveries set next=null,status='cancelled',payload='' where hook=? and next is not null", id)
		}
		exec(tx, "update hooks set enabled=? where id=?", *b.Enabled, id)
	case action == "rotate" && r.Method == "POST":
		hookAccess(tx, u.ID, list, direction)
		exec(tx, "update hooks set secret=? where id=?", a.newSecret(direction, id, out), id)
	case action == "test" && r.Method == "POST" && direction == "out":
		hookAccess(tx, u.ID, list, direction)
		var enabled bool
		check(tx.QueryRow("select enabled from hooks where id=?", id).Scan(&enabled))
		require(enabled, 409, "disabled")
		enqueue(tx, id, "test", nil, nil)
	case action == "deliveries" && r.Method == "GET":
		rows, e := tx.Query("select id,event,created,status,attempts from deliveries where hook=? order by rowid desc limit 50", id)
		check(e)
		defer rows.Close()
		items := []M{}
		for rows.Next() {
			var event, status string
			var created, attempts int
			check(rows.Scan(&id, &event, &created, &status, &attempts))
			items = append(items, M{"id": id, "event": event, "created": created, "status": status, "attempts": attempts})
		}
		check(rows.Err())
		out["items"] = items
	default:
		panic(failure{404, "hook"})
	}
	check(tx.Commit())
	reply(w, out)
}

func (a *App) receive(w http.ResponseWriter, r *http.Request) {
	raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	require(ok && len(raw) == 43, 401, "token")
	key := r.Header.Get("Idempotency-Key")
	require(len(key) <= 128, 400, "key")
	b := M{}
	decode(r, &b)
	for k := range b {
		require(slices.Contains([]string{"title", "important", "notes", "dueDate", "dueTime", "timeZone", "reminder"}, k), 422, "field")
	}
	validate(b)
	hash := digest(enc(b))
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	var hook, user, list string
	require(tx.QueryRow("select id,user,list from hooks where secret=? and enabled and direction='in'", digest(raw)).Scan(&hook, &user, &list) == nil, 401, "token")
	hookAccess(tx, user, list, "in")
	id := uuid.NewString()
	if key != "" {
		var old, prior string
		err := tx.QueryRow("select hash,task from hookRequests where hook=? and key=?", hook, key).Scan(&old, &prior)
		if err == nil {
			require(old == hash, 409, "key_reused")
			w.WriteHeader(201)
			reply(w, M{"id": prior})
			return
		}
		if err != sql.ErrNoRows {
			check(err)
		}
		exec(tx, "insert into hookRequests values(?,?,?,?)", hook, key, hash, id)
	}
	reminder := b["reminder"]
	delete(b, "reminder")
	b["id"] = id
	b["listId"] = list
	b["entityType"] = "task"
	b["completed"] = false
	b["important"] = b["important"] == true
	fields := map[string]int{}
	for k := range b {
		fields[field(k)] = -1
	}
	save(tx, b, fields, "")
	if reminder != nil {
		pid := uuid.NewSHA1(uuid.MustParse(id), []byte(user)).String()
		save(tx, M{"id": pid, "listId": list, "taskId": id, "title": "personal", "entityType": "personal", "reminder": reminder}, map[string]int{"reminder": -1}, user)
	}
	check(tx.Commit())
	w.WriteHeader(201)
	reply(w, M{"id": id})
}
