package nordo

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"database/sql"
	_ "embed"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/google/uuid"
	"golang.org/x/crypto/argon2"
	"io"
	_ "modernc.org/sqlite"
	"net/http"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
	_ "time/tzdata"
)

//go:embed schema.sql
var schema string

//go:embed migrations/003.sql
var hooksSchema string

type M = map[string]any
type App struct {
	DB           *sql.DB
	Proxies      []netip.Prefix
	Registration string
	Dir, Origin  string
	mu           sync.Mutex
	attempts     map[string]int
	window       time.Time
	slots        chan struct{}
}
type account struct {
	ID, Name, Inbox, Device string
	Admin                   bool
	Generation              int
}

func token() string {
	b := make([]byte, 32)
	rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}
func digest(v string) string { return fmt.Sprintf("%x", sha256.Sum256([]byte(v))) }
func enc(v any) string {
	b, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return string(b)
}
func check(err error) {
	if err != nil {
		panic(err)
	}
}
func exec(tx *sql.Tx, q string, args ...any) { _, err := tx.Exec(q, args...); check(err) }
func Open(dir, origin string) (*App, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	db, err := sql.Open("sqlite", filepath.Join(dir, "nordo.db")+"?_pragma=foreign_keys(1)&_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_txlock=immediate")
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	var v int
	if err = db.QueryRow("pragma user_version").Scan(&v); err != nil || v > 3 {
		return nil, errors.New("unsupported database")
	}
	if v == 0 {
		if _, err = db.Exec("BEGIN;" + schema + "COMMIT;"); err != nil {
			return nil, err
		}
	}
	a := &App{DB: db, Dir: dir, Origin: strings.TrimSuffix(origin, "/"), slots: make(chan struct{}, 2)}
	if v < 2 {
		if v == 1 {
			if _, err = a.Backup(); err != nil {
				return nil, err
			}
		}
		_, err = db.Exec("begin;alter table changes add column recorded integer;update changes set recorded=unixepoch();create index changeTime on changes(recorded);create index memberUser on members(user,list);pragma user_version=2;commit")
		if err != nil {
			return nil, err
		}
	}
	if v < 3 {
		if v == 2 {
			if _, err = a.Backup(); err != nil {
				return nil, err
			}
		}
		if _, err = db.Exec("begin;" + hooksSchema + "commit;"); err != nil {
			return nil, err
		}
	}
	var n int
	if err = db.QueryRow("select count(*) from settings where k='tagVersion'").Scan(&n); err != nil {
		return nil, err
	}
	if n == 0 {
		if v == 3 {
			if _, err = a.Backup(); err != nil {
				return nil, err
			}
		}
		tx, e := db.Begin()
		if e != nil {
			return nil, e
		}
		if e = migrateTags(tx); e != nil {
			tx.Rollback()
			return nil, e
		}
		if e = tx.Commit(); e != nil {
			return nil, e
		}
	}
	if _, err = db.Exec(`create index if not exists taskSeries on entities(json_extract(body,'$.recurrenceId'),json_extract(body,'$.sequence')) where kind='task';
		create index if not exists personalTask on entities(json_extract(body,'$.taskId')) where kind='personal'`); err != nil {
		return nil, err
	}
	if err = db.QueryRow("select count(*) from users").Scan(&n); err != nil {
		return nil, err
	}
	if n == 0 {
		if _, err = os.Stat(a.setupPath()); os.IsNotExist(err) {
			err = os.WriteFile(a.setupPath(), []byte(token()), 0600)
		}
		if err != nil {
			return nil, err
		}
	}
	return a, nil
}
func (a *App) setupPath() string { return filepath.Join(a.Dir, "setup-token") }
func password(p, salt string) string {
	return salt + "." + base64.RawStdEncoding.EncodeToString(argon2.IDKey([]byte(p), []byte(salt), 3, 65536, 1, 32))
}
func reply(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	check(json.NewEncoder(w).Encode(v))
}

type failure struct {
	status int
	code   string
}

func require(ok bool, status int, code string) {
	if !ok {
		panic(failure{status, code})
	}
}
func decode(r *http.Request, v any) {
	d := json.NewDecoder(r.Body)
	d.DisallowUnknownFields()
	require(d.Decode(v) == nil && d.Decode(new(any)) == io.EOF, 400, "invalid_json")
}
func (a *App) rateLimit(w http.ResponseWriter, ip string, limit int) {
	a.mu.Lock()
	if time.Since(a.window) > time.Minute {
		a.window = time.Now()
		a.attempts = map[string]int{}
	}
	a.attempts[ip]++
	allowed := a.attempts[ip] <= limit
	a.mu.Unlock()
	if !allowed {
		w.Header().Set("Retry-After", "60")
	}
	require(allowed, 429, "rate_limit")
}
func (a *App) auth(w http.ResponseWriter, r *http.Request, path string) {
	ip, secure := a.client(r)
	a.rateLimit(w, ip, 20)
	select {
	case a.slots <- struct{}{}:
		defer func() { <-a.slots }()
	default:
		panic(failure{429, "busy"})
	}
	var b struct{ Username, Password, Token, DeviceId string }
	decode(r, &b)
	name := strings.TrimSpace(b.Username)
	require(len(name) > 0 && len(name) <= 80 && len(b.Password) >= 10 && len(b.Password) <= 1024, 400, "credentials_length")
	var id, hash string
	if path == "auth/login" {
		err := a.DB.QueryRow("select id,hash from users where name=?", name).Scan(&id, &hash)
		candidate := password(b.Password, strings.Split(hash, ".")[0])
		require(err == nil && subtle.ConstantTimeCompare([]byte(candidate), []byte(hash)) == 1, 401, "invalid_login")
	} else {
		hash = password(b.Password, token())
	}
	tx, err := a.DB.Begin()
	check(err)
	defer tx.Rollback()
	if path != "auth/login" {
		var n int
		check(tx.QueryRow("select count(*) from users").Scan(&n))
		admin := path == "setup"
		if admin {
			data, e := os.ReadFile(a.setupPath())
			info, e2 := os.Stat(a.setupPath())
			require(n == 0 && e == nil && e2 == nil && time.Since(info.ModTime()) < 30*time.Minute && len(data) > 30 && subtle.ConstantTimeCompare(data, []byte(b.Token)) == 1, 403, "setup_denied")
		} else {
			var open string
			check(tx.QueryRow("select v from settings where k='registration'").Scan(&open))
			if a.Registration != "" {
				open = a.Registration
			}
			res, e := tx.Exec("delete from invites where token=? and list='' and expires>unixepoch()", digest(b.Token))
			check(e)
			count, e := res.RowsAffected()
			check(e)
			require(n > 0 && (open == "true" || count == 1), 403, "closed")
		}
		id = uuid.NewString()
		inbox := uuid.NewString()
		_, e := tx.Exec("insert into users(id,name,hash,admin,inbox) values(?,?,?,?,?)", id, name, hash, admin, inbox)
		require(e == nil, 409, "username_taken")
		exec(tx, "insert into members values(?,?,'owner')", inbox, id)
		save(tx, M{"id": inbox, "listId": inbox, "entityType": "list", "title": "Inbox", "inbox": true}, map[string]int{}, "")
	} else {
		var current string
		check(tx.QueryRow("select hash from users where id=?", id).Scan(&current))
		require(current == hash, 401, "invalid_login")
	}
	raw := token()
	device := b.DeviceId
	if device == "" {
		device = uuid.NewString()
	}
	require(uuid.Validate(device) == nil, 400, "device")
	exec(tx, "delete from sessions where expires<=unixepoch() or active<=unixepoch()-2592000")
	exec(tx, "insert into sessions values(?,?,?,unixepoch()+7776000,unixepoch())", digest(raw), id, device)
	check(tx.Commit())
	if path == "setup" {
		os.Remove(a.setupPath())
	}
	out := M{"id": id, "deviceId": device}
	if r.Header.Get("X-Nordo-Client") == "android" {
		out["token"] = raw
	} else {
		http.SetCookie(w, &http.Cookie{Name: "nordo", Value: raw, Path: "/", Secure: secure || strings.HasPrefix(a.Origin, "https://"), HttpOnly: true, SameSite: http.SameSiteStrictMode, MaxAge: 7776000})
	}
	reply(w, out)
}
func (a *App) session(raw string) (account, error) {
	var u account
	err := a.DB.QueryRow("select id,name,inbox,admin,generation,device from users join sessions on users.id=sessions.user where token=? and expires>unixepoch() and active>unixepoch()-2592000", digest(raw)).Scan(&u.ID, &u.Name, &u.Inbox, &u.Admin, &u.Generation, &u.Device)
	return u, err
}
func (a *App) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	defer func() {
		if v := recover(); v != nil {
			f, ok := v.(failure)
			if !ok {
				f = failure{500, "internal"}
			}
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(f.status)
			json.NewEncoder(w).Encode(M{"error": f.code})
		}
	}()
	w.Header().Set("Cache-Control", "no-store")
	if r.URL.Path == "/healthz" {
		reply(w, true)
		return
	}
	if r.URL.Path == "/readyz" {
		check(a.DB.Ping())
		reply(w, true)
		return
	}
	p := strings.TrimPrefix(r.URL.Path, "/api/v1/")
	limit := int64(2 << 20)
	if p == "import" || p == "import/preview" {
		limit = 64 << 20
	}
	r.Body = http.MaxBytesReader(w, r.Body, limit)
	post := r.Method == "POST"
	hook := p == "webhooks" || strings.HasPrefix(p, "webhooks/")
	if hook {
		ip, _ := a.client(r)
		a.rateLimit(w, "hook/"+ip, 120)
		r.Body = http.MaxBytesReader(w, r.Body, 128<<10)
		if p == "webhooks/tasks" && post {
			w.Header().Set("Content-Type", "application/json")
			a.receive(w, r)
			return
		}
	}
	require(post || r.Method == "GET" || (hook && (r.Method == "PATCH" || r.Method == "DELETE")), 405, "method")
	if r.Method != "GET" {
		origin := a.Origin
		if origin == "" {
			origin = "http://" + r.Host
			if _, secure := a.client(r); secure {
				origin = "https://" + r.Host
			}
		}
		require(r.Header.Get("X-Nordo") == "1" && (r.Header.Get("Origin") == "" || r.Header.Get("Origin") == origin), 403, "origin")
	}
	if p == "info" && !post {
		var n int
		check(a.DB.QueryRow("select count(*) from users").Scan(&n))
		reply(w, M{"setup": n == 0, "api": 1})
		return
	}
	if post && (p == "setup" || p == "auth/login" || p == "auth/register") {
		a.auth(w, r, p)
		return
	}
	raw := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if raw == "" {
		if c, e := r.Cookie("nordo"); e == nil {
			raw = c.Value
		}
	}
	u, err := a.session(raw)
	require(err == nil, 401, "unauthorized")
	require(r.Header.Get("X-Nordo-User") == "" || r.Header.Get("X-Nordo-User") == u.ID, 401, "account_changed")
	_, err = a.DB.Exec("update sessions set active=unixepoch() where token=? and active<unixepoch()-300", digest(raw))
	check(err)
	if hook {
		a.hooks(w, r, u, p)
		return
	}
	switch r.Method + " " + p {
	case "GET lists", "GET tasks":
		a.list(w, r, u, p)
	case "GET export":
		a.export(w, r, u)
	case "POST import", "POST import/preview":
		a.importData(w, r, u, p == "import/preview")
	case "POST admin/backup":
		require(u.Admin, 403, "admin")
		path, e := a.Backup()
		check(e)
		reply(w, M{"file": filepath.Base(path)})
	case "GET sync/state":
		var epoch, roles string
		check(a.DB.QueryRow(`select (select v from settings where k='epoch'),
			json_group_object(list,role) from members where user=?`, u.ID).Scan(&epoch, &roles))
		reply(w, M{"epoch": epoch, "generation": u.Generation, "tagVersion": 1, "advanceVersion": 1, "roles": json.RawMessage(roles)})
	case "GET auth/me":
		reply(w, u)
	case "POST auth/logout":
		_, err = a.DB.Exec("delete from sessions where token=?", digest(raw))
		check(err)
		http.SetCookie(w, &http.Cookie{Name: "nordo", Path: "/", MaxAge: -1})
		reply(w, true)
	case "POST sync/push":
		var b struct{ Mutations []Mutation }
		decode(r, &b)
		require(len(b.Mutations) <= 100, 413, "batch")
		results := []M{}
		for _, m := range b.Mutations {
			results = append(results, a.mutate(u, m))
		}
		reply(w, results)
	case "GET sync/pull", "GET sync/snapshot":
		a.pull(w, r, u)
	case "GET events":
		a.events(r.Context(), w, raw)
	default:
		a.manage(w, r, u, p)
	}
}
func (a *App) events(ctx context.Context, w http.ResponseWriter, raw string) {
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("X-Accel-Buffering", "no")
	tick := time.NewTicker(5 * time.Second)
	defer tick.Stop()
	last := ""
	for {
		u, e := a.session(raw)
		if e != nil {
			return
		}
		var rev string
		check(a.DB.QueryRow("select coalesce(max(revision),0) from changes where list in(select list from members where user=?) and private in('',?)", u.ID, u.ID).Scan(&rev))
		key := fmt.Sprint(u.Generation, "/", rev)
		if key != last {
			fmt.Fprintf(w, "data: %s\n\n", rev)
			last = key
		} else {
			fmt.Fprint(w, ": ping\n\n")
		}
		w.(http.Flusher).Flush()
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// SetupToken renews an expired bootstrap code only from the local CLI.
func (a *App) SetupToken() (string, error) {
	tx, e := a.DB.Begin()
	if e != nil {
		return "", e
	}
	defer tx.Rollback()
	var n int
	if e = tx.QueryRow("select count(*) from users").Scan(&n); e != nil {
		return "", e
	}
	if n > 0 {
		return "", errors.New("already initialized")
	}
	file := a.setupPath()
	info, e := os.Stat(file)
	if e != nil {
		return "", e
	}
	if time.Since(info.ModTime()) >= 30*time.Minute {
		if e = os.WriteFile(file, []byte(token()), 0600); e != nil {
			return "", e
		}
	}
	data, e := os.ReadFile(file)
	return string(data), e
}
