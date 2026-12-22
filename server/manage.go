package nordo

import (
	"github.com/google/uuid"
	"net/http"
	"time"
)

func (a *App) manage(w http.ResponseWriter, r *http.Request, u account, p string) {
	var b struct {
		ListId, UserId, DeviceId, Role, Token, Password string
		Open                                            bool
	}
	if r.Method == "POST" {
		decode(r, &b)
	}
	var hash string
	if p == "admin/reset" || p == "auth/password" {
		require(p != "admin/reset" || u.Admin, 403, "admin")
		select {
		case a.slots <- struct{}{}:
			defer func() { <-a.slots }()
		default:
			panic(failure{429, "busy"})
		}
		require(len(b.Password) >= 10 && len(b.Password) <= 1024, 400, "password")
		hash = password(b.Password, token())
	}
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	owner := func() { require(role(tx, u.ID, b.ListId) == "owner", 403, "owner") }
	out := M{"ok": true}
	switch r.Method + " " + p {
	case "POST admin/registration":
		require(a.Registration == "", 409, "managed_by_environment")
		require(u.Admin, 403, "admin")
		exec(tx, "update settings set v=? where k='registration'", enc(b.Open))
	case "POST admin/reset", "POST auth/password":
		if p == "auth/password" {
			b.UserId = u.ID
		} else {
			require(u.Admin, 403, "admin")
		}
		exec(tx, "update users set hash=? where id=?", hash, b.UserId)
		exec(tx, "delete from sessions where user=?", b.UserId)
	case "GET devices", "GET admin/users", "POST members":
		q := "select device,active from sessions where user=?"
		args := []any{u.ID}
		if p == "admin/users" {
			require(u.Admin, 403, "admin")
			q = "select id,name from users"
			args = nil
		}
		if p == "members" {
			owner()
			q = "select user,role from members where list=?"
			args = []any{b.ListId}
		}
		rows, err := tx.Query(q, args...)
		check(err)
		defer rows.Close()
		items := map[string]string{}
		for rows.Next() {
			var id, value string
			check(rows.Scan(&id, &value))
			items[id] = value
		}
		check(rows.Err())
		out["items"] = items
	case "POST devices/revoke":
		exec(tx, "delete from sessions where user=? and device=?", u.ID, b.DeviceId)
	case "POST invite/revoke":
		var list string
		e = tx.QueryRow("select list from invites where token=?", digest(b.Token)).Scan(&list)
		require(e == nil, 404, "unknown_invite")
		require((list == "" && u.Admin) || role(tx, u.ID, list) == "owner", 403, "denied")
		exec(tx, "delete from invites where token=?", digest(b.Token))
	case "POST invite":
		if b.ListId == "" {
			require(u.Admin, 403, "admin")
		} else {
			owner()
			require(b.Role == "editor" || b.Role == "viewer", 400, "role")
		}
		t := token()
		exec(tx, "insert into invites values(?,?,?,?)", digest(t), b.ListId, b.Role, time.Now().Add(24*time.Hour).Unix())
		out["token"] = t
	case "POST accept":
		e = tx.QueryRow("delete from invites where token=? and expires>unixepoch() and list<>'' returning list,role", digest(b.Token)).Scan(&b.ListId, &b.Role)
		require(e == nil, 403, "invite")
		require(role(tx, u.ID, b.ListId) == "", 409, "member")
		var active int
		check(tx.QueryRow("select count(*) from entities where id=? and kind='list' and json_extract(body,'$.deletedAt') is null", b.ListId).Scan(&active))
		require(active == 1, 409, "list_deleted")
		exec(tx, "insert into members values(?,?,?)", b.ListId, u.ID, b.Role)
		exec(tx, "update users set generation=generation+1 where id=?", u.ID)
	case "POST member":
		require(uuid.Validate(b.UserId) == nil && role(tx, b.UserId, b.ListId) != "owner", 403, "owner")
		if b.UserId != u.ID || b.Role != "" {
			owner()
		}
		if b.Role == "" {
			exec(tx, "delete from members where user=? and list=?", b.UserId, b.ListId)
		} else {
			require(b.Role == "editor" || b.Role == "viewer", 400, "role")
			exec(tx, "update members set role=? where list=? and user=?", b.Role, b.ListId, b.UserId)
		}
		exec(tx, "update users set generation=generation+1 where id=?", b.UserId)
	default:
		panic(failure{404, "not_found"})
	}
	check(tx.Commit())
	reply(w, out)
}
