package nordo

import (
	"context"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"log/slog"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"syscall"
	"time"

	"github.com/google/uuid"
)

func enqueue(tx *sql.Tx, hook, event string, b M, schedule any) {
	id := uuid.NewString()
	payload := M{"id": id, "event": event, "timestamp": time.Now().UTC().Format(time.RFC3339Nano)}
	if b != nil {
		payload["task"] = M{"id": b["id"], "listId": b["listId"], "title": b["title"], "completed": b["completed"] == true, "important": b["important"] == true}
	}
	exec(tx, `insert into deliveries(id,hook,event,task,payload,schedule) values(?,?,?,?,?,?) on conflict(hook,event,task,schedule) do nothing`, id, hook, event, b["id"], enc(payload), schedule)
}

func taskEvents(tx *sql.Tx, b M) {
	rows, e := tx.Query("select id,events from hooks where list=? and direction='out' and enabled", b["listId"])
	check(e)
	defer rows.Close()
	event := ""
	for rows.Next() {
		var hook, ev string
		check(rows.Scan(&hook, &ev))
		if event == "" {
			var done bool
			err := tx.QueryRow("select coalesce(json_extract(body,'$.completed'),0) from entities where id=?", b["id"]).Scan(&done)
			if err != sql.ErrNoRows {
				check(err)
			}
			switch {
			case b["deletedAt"] != nil:
				event = "task.deleted"
			case err == sql.ErrNoRows:
				event = "task.created"
			case done && b["completed"] != true:
				event = "task.reopened"
			case !done && b["completed"] == true:
				event = "task.completed"
			default:
				event = "task.updated"
			}
		}
		if strings.Contains(ev, event) {
			enqueue(tx, hook, event, b, nil)
		}
	}
	check(rows.Err())
}

func deadline(b M) string {
	day := str(b["dueDate"])
	if !validDate(day) {
		return ""
	}
	loc, e := time.LoadLocation(str(b["timeZone"]))
	if e != nil {
		loc = time.UTC
	}
	clock := str(b["dueTime"])
	if clock == "" {
		d, _ := time.Parse(time.DateOnly, day)
		day = d.AddDate(0, 0, 1).Format(time.DateOnly)
		clock = "00:00"
	}
	return wallTime(day+"T"+clock, loc).UTC().Format(time.RFC3339)
}

func (a *App) schedules(now time.Time) {
	tx, e := a.DB.Begin()
	check(e)
	defer tx.Rollback()
	rows, e := tx.Query(`select h.id,h.events,t.body,coalesce(json_extract(p.body,'$.reminder'),'')
 from hooks h join entities t on t.list=h.list and t.kind='task'
 left join entities p on p.kind='personal' and p.private=h.user and json_extract(p.body,'$.taskId')=t.id and json_extract(p.body,'$.deletedAt') is null
 where exists(select 1 from entities l where l.id=h.list and json_extract(l.body,'$.deletedAt') is null)
 and h.enabled and h.direction='out' and (h.events like '%task.reminder%' or h.events like '%task.overdue%')
 and json_extract(t.body,'$.deletedAt') is null and not coalesce(json_extract(t.body,'$.completed'),0) and not coalesce(json_extract(t.body,'$.notToDo'),0)`)
	check(e)
	defer rows.Close()
	for rows.Next() {
		var id, ev, body, reminder string
		check(rows.Scan(&id, &ev, &body, &reminder))
		var b M
		check(json.Unmarshal([]byte(body), &b))
		for event, stamp := range map[string]string{"task.reminder": reminder, "task.overdue": deadline(b)} {
			at, err := time.Parse(time.RFC3339Nano, stamp)
			if strings.Contains(ev, event) && err == nil && !at.After(now) {
				enqueue(tx, id, event, b, stamp)
			}
		}
	}
	check(rows.Err())
	exec(tx, "delete from deliveries where next is null and schedule is null and created<unixepoch()-2592000")
	check(tx.Commit())
}

var blocked = []netip.Prefix{
	netip.MustParsePrefix("0.0.0.0/8"), netip.MustParsePrefix("100.64.0.0/10"), netip.MustParsePrefix("192.0.0.0/24"), netip.MustParsePrefix("198.18.0.0/15"), netip.MustParsePrefix("240.0.0.0/4"), netip.MustParsePrefix("168.63.129.16/32"), netip.MustParsePrefix("2002::/16"), netip.MustParsePrefix("2001::/32"),
}

func publicIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.Zone() != "" || (ip.Is6() && !netip.MustParsePrefix("2000::/3").Contains(ip)) {
		return false
	}
	for _, p := range blocked {
		if p.Contains(ip) {
			return false
		}
	}
	return true
}

// Check the actual socket address after DNS resolution, including fallback addresses.
var hookClient = &http.Client{Timeout: 10 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }, Transport: &http.Transport{
	DisableKeepAlives: true,
	DialContext: (&net.Dialer{Control: func(_, addr string, _ syscall.RawConn) error {
		endpoint, err := netip.ParseAddrPort(addr)
		if err != nil || !publicIP(endpoint.Addr()) {
			return errors.New("blocked address")
		}
		return nil
	}}).DialContext,
}}

func (a *App) sendHook(ctx context.Context, client *http.Client, id, url, secret, payload string) bool {
	c, e := a.hookCipher(false)
	if e != nil {
		return false
	}
	raw, e := base64.StdEncoding.DecodeString(secret)
	if e != nil || len(raw) < c.Overhead() {
		return false
	}
	key, e := c.Open(nil, nil, raw, []byte(id))
	if e != nil {
		return false
	}
	req, e := http.NewRequestWithContext(ctx, "POST", url, strings.NewReader(payload))
	if e != nil || req.URL.Scheme != "https" {
		return false
	}
	req.Header.Set("Authorization", "Bearer "+string(key))
	req.Header.Set("Content-Type", "application/json")
	res, e := client.Do(req)
	if e != nil {
		return false
	}
	res.Body.Close()
	return res.StatusCode >= 200 && res.StatusCode < 300
}

func (a *App) deliver(ctx context.Context, client *http.Client) bool {
	var id, hook, url, secret, payload, event, body, stamp, reminder string
	var attempts int
	var allowed bool
	err := a.DB.QueryRow(`select d.id,h.id,h.url,h.secret,d.payload,d.event,d.attempts,coalesce(t.body,'{}'),coalesce(d.schedule,''),coalesce(json_extract(p.body,'$.reminder'),''),
 h.enabled and exists(select 1 from members m join entities l on l.id=m.list where m.user=h.user and m.list=h.list and m.role='owner' and json_extract(l.body,'$.deletedAt') is null)
 and (d.task is null or (t.id is not null and t.list=h.list))
 from deliveries d join hooks h on h.id=d.hook left join entities t on t.id=d.task
 left join entities p on p.kind='personal' and p.private=h.user and json_extract(p.body,'$.taskId')=t.id and json_extract(p.body,'$.deletedAt') is null
 where d.next<=unixepoch() order by d.next,d.rowid limit 1`).Scan(&id, &hook, &url, &secret, &payload, &event, &attempts, &body, &stamp, &reminder, &allowed)
	if err == sql.ErrNoRows {
		return false
	}
	check(err)
	if stamp != "" {
		var b M
		check(json.Unmarshal([]byte(body), &b))
		allowed = allowed && b["completed"] != true && b["deletedAt"] == nil && ((event == "task.reminder" && stamp == reminder) || (event == "task.overdue" && stamp == deadline(b)))
	}
	var next any
	status := "cancelled"
	if allowed {
		delays := []int{1, 5, 30, 120, 360}
		if a.sendHook(ctx, client, hook, url, secret, payload) {
			status = "sent"
		} else if attempts < len(delays) {
			status = "retry"
			next = time.Now().Unix() + int64(delays[attempts]*60)
		} else {
			status = "failed"
		}
		attempts++
	}
	if ctx.Err() != nil {
		return false
	}
	if next == nil {
		payload = ""
	}
	_, err = a.DB.Exec("update deliveries set attempts=?,status=?,next=?,payload=? where id=? and next is not null", attempts, status, next, payload, id)
	check(err)
	return true
}

func (a *App) RunHooks(ctx context.Context) {
	var scan time.Time
	for ctx.Err() == nil {
		more := false
		func() {
			defer func() {
				if recover() != nil {
					slog.Error("webhook worker failed")
				}
			}()
			if now := time.Now(); !now.Before(scan) {
				a.schedules(now)
				scan = now.Add(time.Minute)
			}
			more = a.deliver(ctx, hookClient)
		}()
		if !more {
			select {
			case <-ctx.Done():
				return
			case <-time.After(2 * time.Second):
			}
		}
	}
}
