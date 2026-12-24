package nordo

import (
	"context"
	"database/sql"
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"time"
)

func Verify(path string) error {
	db, e := sql.Open("sqlite", (&url.URL{Scheme: "file", Path: path, RawQuery: "mode=ro"}).String())
	if e != nil {
		return e
	}
	defer db.Close()
	var result string
	var bad, version int
	if e = db.QueryRow("pragma integrity_check").Scan(&result); e != nil {
		return e
	}
	if e = db.QueryRow("select count(*) from pragma_foreign_key_check").Scan(&bad); e != nil {
		return e
	}
	if e = db.QueryRow("pragma user_version").Scan(&version); e != nil {
		return e
	}
	if result != "ok" || bad != 0 || (version != 1 && version != 2 && version != 3) {
		return fmt.Errorf("invalid backup")
	}
	return db.QueryRow("select count(*) from entities").Scan(&bad)
}
func (a *App) Backup() (string, error) {
	path := filepath.Join(a.Dir, "backup-"+time.Now().UTC().Format("20060102-150405.000000000")+".sqlite")
	if _, e := a.DB.Exec("vacuum into ?", path+".tmp"); e != nil {
		return "", e
	}
	if e := Verify(path + ".tmp"); e != nil {
		return "", e
	}
	return path, os.Rename(path+".tmp", path)
}
func (a *App) Restore(path string) error {
	if e := Verify(path); e != nil {
		return e
	}
	if _, e := a.Backup(); e != nil {
		return e
	}
	db, e := a.DB.Conn(context.Background())
	if e != nil {
		return e
	}
	defer db.Close()
	ctx := context.Background()
	if _, e = db.ExecContext(ctx, "attach database ? as old", path); e != nil {
		return e
	}
	defer db.ExecContext(ctx, "detach database old")
	tx, e := db.BeginTx(ctx, nil)
	if e != nil {
		return e
	}
	defer tx.Rollback()
	if _, e = tx.Exec("delete from merged;delete from hooks;delete from sessions;delete from members;delete from users;"); e != nil {
		return e
	}
	if _, e = tx.Exec("delete from changes"); e != nil {
		return e
	}
	for _, table := range []string{"users", "members", "settings", "entities", "receipts", "invites"} {
		if _, e = tx.Exec("delete from " + table + ";insert into " + table + " select * from old." + table); e != nil {
			return e
		}
	}
	var version int
	if e = tx.QueryRow("pragma old.user_version").Scan(&version); e != nil {
		return e
	}
	if version >= 3 {
		if _, e = tx.Exec("insert into merged select * from old.merged;insert into hooks select * from old.hooks;update hooks set enabled=0;insert into hookRequests select * from old.hookRequests"); e != nil {
			return e
		}
	}
	if _, e = tx.Exec("update settings set v=hex(randomblob(16)) where k='epoch';delete from invites"); e != nil {
		return e
	}
	if e = migrateTags(tx); e != nil {
		return e
	}
	return tx.Commit()
}
