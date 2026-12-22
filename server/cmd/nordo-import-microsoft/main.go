// Command nordo-import-microsoft exports the signed-in user's Microsoft To Do lists.
package main

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"github.com/google/uuid"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
)

type obj = map[string]any

const auth = "https://login.microsoftonline.com/common/oauth2/v2.0/"
const graph = "https://graph.microsoft.com/v1.0/me/todo/lists"

var client = http.Client{Timeout: 30 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

func must(e error) {
	if e != nil {
		panic(e)
	}
}
func post(path string, form url.Values) map[string]any {
	r, e := client.PostForm(auth+path, form)
	must(e)
	defer r.Body.Close()
	var out obj
	must(json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&out))
	return out
}
func login(id string) string {
	d := post("devicecode", url.Values{"client_id": {id}, "scope": {"https://graph.microsoft.com/Tasks.Read"}})
	if d["device_code"] == nil {
		panic("device flow unavailable")
	}
	fmt.Fprintln(os.Stderr, d["message"])
	interval := time.Second * time.Duration(d["interval"].(float64))
	for end := time.Now().Add(time.Second * time.Duration(d["expires_in"].(float64))); time.Now().Before(end); {
		time.Sleep(interval)
		r := post("token", url.Values{"client_id": {id}, "grant_type": {"urn:ietf:params:oauth:grant-type:device_code"}, "device_code": {d["device_code"].(string)}})
		switch r["error"] {
		case "authorization_pending":
			continue
		case "slow_down":
			interval += 5 * time.Second
			continue
		case nil:
			return r["access_token"].(string)
		default:
			panic("authorization declined")
		}
	}
	panic("authorization expired")
}
func pages[T any](uri, key string) []T {
	var all []T
	for uri != "" {
		u, e := url.Parse(uri)
		must(e)
		if u.Scheme != "https" || u.Host != "graph.microsoft.com" || u.User != nil {
			panic("unexpected pagination host")
		}
		var page struct {
			Value []T
			Next  string `json:"@odata.nextLink"`
		}
		for retry := 0; ; retry++ {
			req, e := http.NewRequest("GET", uri, nil)
			must(e)
			req.Header.Set("Authorization", "Bearer "+key)
			res, e := client.Do(req)
			must(e)
			if (res.StatusCode == 429 || res.StatusCode >= 500) && retry < 5 {
				res.Body.Close()
				wait, e := time.ParseDuration(res.Header.Get("Retry-After") + "s")
				if e != nil {
					wait = time.Second << retry
				}
				time.Sleep(wait)
				continue
			}
			if res.StatusCode != 200 {
				res.Body.Close()
				panic(errors.New(res.Status))
			}
			e = json.NewDecoder(io.LimitReader(res.Body, 32<<20)).Decode(&page)
			res.Body.Close()
			must(e)
			break
		}
		all = append(all, page.Value...)
		uri = page.Next
	}
	return all
}

type list struct{ ID, DisplayName, WellknownListName string }
type step struct {
	ID, DisplayName string
	IsChecked       bool
}
type date struct{ DateTime, TimeZone string }
type task struct {
	ID, Title, Status, Importance                    string
	Body                                             struct{ Content, ContentType string }
	DueDateTime, CompletedDateTime, ReminderDateTime date
	IsReminderOn, HasAttachments                     bool
	Recurrence                                       *struct {
		Pattern struct {
			Type                 string
			Interval, DayOfMonth int
			DaysOfWeek           []string
		}
		Range struct{ Type, EndDate string }
	}
}

func id(s string) string { return uuid.NewSHA1(uuid.NameSpaceURL, []byte(graph+"/"+s)).String() }
func instant(d date) string {
	if d.TimeZone == "" {
		return ""
	}
	zone, e := time.LoadLocation(d.TimeZone)
	if e != nil {
		return ""
	}
	t, e := time.ParseInLocation("2006-01-02T15:04:05", strings.TrimSuffix(d.DateTime, "Z"), zone)
	if e != nil {
		return ""
	}
	return t.UTC().Format(time.RFC3339)
}
func convert(t task, lid string, steps []step) (obj, []string) {
	b := obj{"id": id(t.ID), "listId": lid, "entityType": "task", "title": t.Title, "completed": t.Status == "completed", "important": t.Importance == "high", "notes": t.Body.Content}
	var warnings []string
	if t.Body.ContentType == "html" {
		warnings = append(warnings, "HTML stored as plain text")
	}
	if t.HasAttachments {
		warnings = append(warnings, "attachments omitted")
	}
	if len(t.DueDateTime.DateTime) >= 10 {
		b["dueDate"] = t.DueDateTime.DateTime[:10]
	}
	if s := instant(t.CompletedDateTime); s != "" {
		b["completedAt"] = s
	}
	if t.IsReminderOn {
		if s := instant(t.ReminderDateTime); s != "" {
			b["reminder"] = s
		} else {
			warnings = append(warnings, "unsupported reminder time zone")
		}
	}
	if r := t.Recurrence; r != nil {
		p := r.Pattern
		freq := map[string]string{"daily": "daily", "weekly": "weekly", "absoluteMonthly": "monthly", "absoluteYearly": "yearly"}[p.Type]
		if freq == "" || b["dueDate"] == nil || r.Range.Type == "numbered" {
			warnings = append(warnings, "unsupported recurrence")
		} else {
			rule := obj{"frequency": freq, "interval": p.Interval, "monthDay": p.DayOfMonth}
			var days []int
			for _, s := range p.DaysOfWeek {
				for i, d := range []string{"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"} {
					if strings.EqualFold(d, s) {
						days = append(days, i+1)
					}
				}
			}
			if len(days) > 0 {
				rule["weekdays"] = days
			}
			if r.Range.Type == "endDate" {
				rule["endDate"] = r.Range.EndDate
			}
			b["recurrence"] = rule
		}
	}
	children := []obj{}
	for _, s := range steps {
		children = append(children, obj{"id": id(s.ID), "title": s.DisplayName, "completed": s.IsChecked})
	}
	b["steps"] = children
	return b, warnings
}
func main() {
	defer func() {
		if recover() != nil {
			fmt.Fprintln(os.Stderr, "Migration failed. Check client configuration, consent, connectivity and output path.")
			os.Exit(1)
		}
	}()
	app := flag.String("client-id", "", "public application client ID")
	path := flag.String("out", "nordo.json", "new output file")
	flag.Parse()
	if *app == "" {
		flag.Usage()
		os.Exit(2)
	}
	key := login(*app)
	items := []obj{}
	for _, l := range pages[list](graph, key) {
		lid := id(l.ID)
		items = append(items, obj{"id": lid, "entityType": "list", "listId": lid, "title": l.DisplayName, "inbox": l.WellknownListName == "defaultList"})
		root := graph + "/" + url.PathEscape(l.ID) + "/tasks"
		for _, t := range pages[task](root, key) {
			children := pages[step](root+"/"+url.PathEscape(t.ID)+"/checklistItems", key)
			b, w := convert(t, lid, children)
			for _, msg := range w {
				fmt.Fprintln(os.Stderr, b["id"], msg)
			}
			items = append(items, b)
		}
	}
	fmt.Fprintln(os.Stderr, "Preview:", len(items), "records. Sharing, My Day, categories and links are not transferred.")
	f, e := os.OpenFile(*path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	must(e)
	must(json.NewEncoder(f).Encode(obj{"format": "nordo", "version": 1, "items": items}))
	must(f.Close())
}
