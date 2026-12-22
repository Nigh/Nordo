package nordo

import (
	"encoding/json"
	"github.com/google/uuid"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func TestRecovery(t *testing.T) {
	a, e := Open(t.TempDir(), "")
	check(e)
	defer a.DB.Close()
	request := func(p, key string, b any, want int) []byte {
		method := "GET"
		if b != nil {
			method = "POST"
		}
		r := httptest.NewRequest(method, "/api/v1/"+p, strings.NewReader(enc(b)))
		r.Header.Set("X-Nordo", "1")
		r.Header.Set("X-Nordo-Client", "android")
		r.Header.Set("Authorization", "Bearer "+key)
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatal(p, w.Code, w.Body.String())
		}
		return w.Body.Bytes()
	}
	setup, e := os.ReadFile(a.setupPath())
	check(e)
	credentials := M{"username": "admin", "password": token(), "token": string(setup), "deviceId": uuid.NewString()}
	var out M
	check(json.Unmarshal(request("setup", "", credentials, 200), &out))
	key := str(out["token"])
	u, e := a.session(key)
	check(e)
	op := Mutation{uuid.NewString(), u.Device, uuid.NewString(), "task", "create", 0, M{"title": "before backup", "listId": u.Inbox}}
	batch := M{"mutations": []Mutation{op}}
	first := request("sync/push", key, batch, 200)
	if string(first) != string(request("sync/push", key, batch, 200)) {
		t.Fatal("lost response retry changed receipt")
	}
	var snap M
	check(json.Unmarshal(request("sync/snapshot", key, nil, 200), &snap))
	old := "sync/pull?cursor=" + str(snap["cursor"])
	file, e := a.Backup()
	check(e)
	op.EntityID = uuid.NewString()
	op.MutationID = uuid.NewString()
	op.Patch["title"] = "after backup"
	request("sync/push", key, M{"mutations": []Mutation{op}}, 200)
	check(a.Compact(0))
	request(old, key, nil, 410)
	check(a.Restore(file))
	request("auth/me", key, nil, 401)
	check(json.Unmarshal(request("auth/login", "", credentials, 200), &out))
	key = str(out["token"])
	request(old, key, nil, 410)
	contents := string(request("sync/snapshot", key, nil, 200))
	if !strings.Contains(contents, "before backup") || strings.Contains(contents, "after backup") {
		t.Fatal("unexpected restore")
	}
}
func TestSetupAndCSRF(t *testing.T) {
	a, e := Open(t.TempDir(), "https://example.test")
	check(e)
	defer a.DB.Close()
	old, e := a.SetupToken()
	check(e)
	expired := time.Now().Add(-time.Hour)
	check(os.Chtimes(a.setupPath(), expired, expired))
	fresh, e := a.SetupToken()
	check(e)
	if old == fresh {
		t.Fatal("expired token reused")
	}
	post := func(origin, header string, want int) *httptest.ResponseRecorder {
		r := httptest.NewRequest("POST", "https://example.test/api/v1/setup", strings.NewReader(enc(M{"username": "user", "password": token(), "token": fresh})))
		r.Header.Set("Origin", origin)
		r.Header.Set("X-Nordo", header)
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatal(w.Code)
		}
		return w
	}
	post("https://elsewhere.test", "1", 403)
	post("https://example.test", "", 403)
	w := post("https://example.test", "1", 200)
	cookie := w.Result().Cookies()[0]
	if !cookie.HttpOnly || !cookie.Secure || cookie.SameSite != http.SameSiteStrictMode || strings.Contains(w.Body.String(), cookie.Value) {
		t.Fatal("insecure cookie")
	}
	if _, e = a.SetupToken(); e == nil {
		t.Fatal("setup reopened")
	}
}
