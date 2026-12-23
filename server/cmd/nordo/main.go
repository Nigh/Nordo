package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	n "github.com/Nigh/Nordo/server"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"
)

func env(k, d string) string {
	if v := os.Getenv("NORDO_" + k); v != "" {
		return v
	}
	return d
}
func must(e error) {
	if e != nil {
		slog.Error("nordo", "error", e)
		os.Exit(1)
	}
}
func main() {
	syscall.Umask(0077)
	args := os.Args[1:]
	cmd := "serve"
	if len(args) > 0 && args[0][0] != '-' {
		cmd = args[0]
		args = args[1:]
	}
	dir := flag.String("data-dir", env("DATA_DIR", "/data"), "database directory")
	host := flag.String("host", env("HOST", "0.0.0.0"), "bind address")
	port := flag.String("port", env("PORT", "8080"), "port")
	origin := flag.String("base-url", env("BASE_URL", ""), "external origin")
	registration := flag.String("allow-registration", env("ALLOW_REGISTRATION", ""), "true or false")
	level := flag.String("log-level", env("LOG_LEVEL", "info"), "log level")
	trusted := flag.String("trusted-proxies", env("TRUSTED_PROXIES", ""), "comma-separated CIDRs")
	retention := flag.String("change-retention-days", env("CHANGE_RETENTION_DAYS", "90"), "days to retain")
	must(flag.CommandLine.Parse(args))
	var l slog.Level
	must(l.UnmarshalText([]byte(*level)))
	slog.SetLogLoggerLevel(l)
	if cmd == "version" {
		fmt.Println("Nordo 0.1.0 API v1")
		return
	}
	if cmd == "health" {
		r, e := http.Get("http://127.0.0.1:" + *port + "/readyz")
		must(e)
		if r.StatusCode != 200 {
			os.Exit(1)
		}
		return
	}
	path, e := filepath.Abs(*dir)
	must(e)
	must(os.MkdirAll(path, 0700))
	if cmd == "serve" || cmd == "restore" {
		lock, e := os.OpenFile(filepath.Join(path, "service.lock"), os.O_CREATE|os.O_RDWR, 0600)
		must(e)
		defer lock.Close()
		must(syscall.Flock(int(lock.Fd()), syscall.LOCK_EX|syscall.LOCK_NB))
	}
	a, e := n.Open(path, *origin)
	must(e)
	defer a.DB.Close()
	a.Proxies, e = n.TrustedProxies(*trusted)
	must(e)
	a.Registration = *registration
	days, e := strconv.Atoi(*retention)
	must(e)
	if days < 0 || days > 36500 {
		must(errors.New("invalid retention"))
	}
	switch cmd {
	case "setup-token":
		data, e := a.SetupToken()
		must(e)
		fmt.Println(data)
		return
	case "backup":
		file, e := a.Backup()
		must(e)
		fmt.Println(file)
		return
	case "restore":
		must(a.Restore(flag.Arg(0)))
		return
	case "check":
		must(n.Verify(filepath.Join(path, "nordo.db")))
		return
	case "compact":
		_, e := a.DB.Exec("begin;update settings set v=(select v from settings where k='revision') where k='floor';delete from changes;commit")
		must(e)
		return
	case "serve":
	default:
		must(errors.New("unknown command"))
	}
	if *registration != "" {
		if *registration != "true" && *registration != "false" {
			must(errors.New("invalid registration"))
		}

	}
	mux := http.NewServeMux()
	mux.Handle("/api/", a)
	mux.Handle("/readyz", a)
	mux.Handle("/healthz", a)
	mux.Handle("/", assets())
	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer cancel()
	go a.RunHooks(ctx)
	s := http.Server{Addr: net.JoinHostPort(*host, *port), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 30 * time.Second, IdleTimeout: 60 * time.Second, BaseContext: func(net.Listener) context.Context { return ctx }, Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; object-src 'none'; base-uri 'none'")
		mux.ServeHTTP(w, r)
	})}
	go func() {
		if e := s.ListenAndServe(); !errors.Is(e, http.ErrServerClosed) {
			must(e)
		}
	}()
	<-ctx.Done()
	timeout, stop := context.WithTimeout(context.Background(), 10*time.Second)
	defer stop()
	must(s.Shutdown(timeout))
}
