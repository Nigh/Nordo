package nordo

import (
	"database/sql"
	"encoding/json"
	"github.com/google/uuid"
	"strings"
)

func tagSet(raw any) map[string]bool {
	ids := map[string]bool{}
	if raw == nil {
		return ids
	}
	arr, ok := raw.([]any)
	require(ok && len(arr) <= 1000, 422, "tagIds")
	for _, v := range arr {
		id := str(v)
		require(uuid.Validate(id) == nil, 422, "tag")
		ids[id] = true
	}
	return ids
}
func changeTags(b M, add, remove any) {
	ids := tagSet(b["tagIds"])
	for id := range tagSet(add) {
		ids[id] = true
	}
	for id := range tagSet(remove) {
		delete(ids, id)
	}
	out := []any{}
	for id := range ids {
		out = append(out, id)
	}
	b["tagIds"] = out
}
func tagOwners(b M) []M {
	owners := []M{b}
	steps, _ := b["steps"].([]any)
	for _, s := range steps {
		if m, ok := s.(M); ok {
			owners = append(owners, m)
		}
	}
	return owners
}
func checkTags(tx *sql.Tx, b M) {
	if b["entityType"] == "tag" {
		b["title"] = strings.TrimSpace(str(b["title"]))
		rows, e := tx.Query("select json_extract(body,'$.title') from entities where kind='tag' and list=? and id<>? and json_extract(body,'$.deletedAt') is null", b["listId"], b["id"])
		check(e)
		defer rows.Close()
		for rows.Next() {
			var name string
			check(rows.Scan(&name))
			require(!strings.EqualFold(name, str(b["title"])), 409, "tag_exists")
		}
		check(rows.Err())
	}
	if b["entityType"] != "task" {
		return
	}
	seen := map[string]bool{}
	for _, owner := range tagOwners(b) {
		for id := range tagSet(owner["tagIds"]) {
			if seen[id] {
				continue
			}
			var n int
			check(tx.QueryRow("select count(*) from entities where id=? and kind='tag' and list=? and json_extract(body,'$.deletedAt') is null", id, b["listId"]).Scan(&n))
			require(n == 1, 422, "tag")
			seen[id] = true
		}
	}
}
func unlinkTag(tx *sql.Tx, b M) {
	rows, e := tx.Query("select body,fields from entities where list=? and kind='task' and instr(body,?)>0", b["listId"], b["id"])
	check(e)
	defer rows.Close()
	for rows.Next() {
		var raw, f string
		check(rows.Scan(&raw, &f))
		var task M
		var fields map[string]int
		check(json.Unmarshal([]byte(raw), &task))
		check(json.Unmarshal([]byte(f), &fields))
		changed := false
		for i, owner := range tagOwners(task) {
			if tagSet(owner["tagIds"])[str(b["id"])] {
				changeTags(owner, nil, []any{b["id"]})
				changed = true
				if i > 0 {
					fields["steps"] = -1
				} else {
					fields["tagIds"] = -1
				}
			}
		}
		if changed {
			save(tx, task, fields, "")
		}
	}
	check(rows.Err())
}

// A new generation forces a snapshot without replaying legacy tasks through webhooks.
func migrateTags(tx *sql.Tx) error {
	var n int
	if err := tx.QueryRow("select count(*) from settings where k='tagVersion'").Scan(&n); err != nil || n > 0 {
		return err
	}
	// Fold only isolated lists into a private inbox. Sharing, invitations and
	// webhook subscriptions must never gain access to another list's tasks.
	_, err := tx.Exec(`
 create temp table legacy_tags as
 select e.id source, e.list destination, lower(hex(randomblob(4))||'-'||hex(randomblob(2))||'-4'||substr(hex(randomblob(2)),2)||'-8'||substr(hex(randomblob(2)),2)||'-'||hex(randomblob(6))) tag
 from entities e where kind='list' and not coalesce(json_extract(body,'$.inbox'),0);
 create unique index legacy_source on legacy_tags(source);
 update legacy_tags as t set destination=u.inbox,tag=t.source
 from members m join users u on u.id=m.user join entities l on l.id=m.list
 where m.list=t.source and m.role='owner' and json_extract(l.body,'$.deletedAt') is null
 and exists(select 1 from members where list=u.inbox and user=u.id and role='owner')
 and not exists(select 1 from members where list in(m.list,u.inbox) and user<>u.id)
 and not exists(select 1 from hooks where list in(m.list,u.inbox))
 and not exists(select 1 from invites where list in(m.list,u.inbox) and expires>unixepoch())
 and not exists(select 1 from entities x join members y on y.list=x.id
 where y.user=u.id and x.kind='list' and x.id<>l.id and lower(trim(json_extract(x.body,'$.title')))=lower(trim(json_extract(l.body,'$.title'))));
 insert into entities select t.tag,t.source,'tag','',json_set(e.body,'$.id',t.tag,'$.entityType','tag'),e.fields,e.revision
 from legacy_tags t join entities e on e.id=t.source where t.source=t.destination;
 update entities as e set body=json_set(e.body,'$.tagIds',json_array(t.tag))
 from legacy_tags t where e.kind='task' and e.list=t.source;
 update entities as e set list=t.destination,body=json_set(e.body,'$.listId',t.destination)
 from legacy_tags t where e.list=t.source and t.destination<>t.source;
 update entities set kind='tag',body=json_set(body,'$.entityType','tag','$.legacyList',json('true'))
 where id in(select source from legacy_tags where source<>destination);
 delete from members where list in(select source from legacy_tags where source<>destination);
 update users set generation=generation+1 where exists(select 1 from legacy_tags);
 drop table legacy_tags;
 insert into settings values('tagVersion','1')`)
	return err
}

// Route creations queued offline before the owner's private list became a tag.
func legacyTag(tx *sql.Tx, u account, id string) bool {
	if id == u.Inbox {
		return false
	}
	var n int
	check(tx.QueryRow("select count(*) from entities where id=? and list=? and kind='tag' and json_extract(body,'$.legacyList')=1 and json_extract(body,'$.deletedAt') is null", id, u.Inbox).Scan(&n))
	return n == 1
}

func clearDoing(tx *sql.Tx, task any) {
	rows, e := tx.Query("select private,body,fields from entities where kind='personal' and json_extract(body,'$.taskId')=? and json_extract(body,'$.doing')=1", task)
	check(e)
	defer rows.Close()
	for rows.Next() {
		var user, raw, f string
		check(rows.Scan(&user, &raw, &f))
		var pref M
		var fields map[string]int
		check(json.Unmarshal([]byte(raw), &pref))
		check(json.Unmarshal([]byte(f), &fields))
		pref["doing"] = false
		fields["doing"] = -1
		save(tx, pref, fields, user)
	}
	check(rows.Err())
}
