package nordo

import (
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"strings"
)

func TrustedProxies(raw string) ([]netip.Prefix, error) {
	if raw == "" {
		return nil, nil
	}
	var result []netip.Prefix
	for _, entry := range strings.Split(raw, ",") {
		v := strings.TrimSpace(entry)
		p, e := netip.ParsePrefix(v)
		if e != nil {
			ip, err := netip.ParseAddr(v)
			if err != nil {
				return nil, fmt.Errorf("invalid trusted proxy %q", v)
			}
			p = netip.PrefixFrom(ip, ip.BitLen())
		}
		result = append(result, p)
	}
	return result, nil
}
func (a *App) client(r *http.Request) (string, bool) {
	host, _, _ := net.SplitHostPort(r.RemoteAddr)
	addr, _ := netip.ParseAddr(host)
	trusted := func(ip netip.Addr) bool {
		for _, p := range a.Proxies {
			if p.Contains(ip.Unmap()) {
				return true
			}
		}
		return false
	}
	https := r.TLS != nil
	if trusted(addr) {
		https = https || r.Header.Get("X-Forwarded-Proto") == "https"
		chain := strings.Split(r.Header.Get("X-Forwarded-For"), ",")
		for i := len(chain) - 1; i >= 0 && trusted(addr); i-- {
			next, e := netip.ParseAddr(strings.TrimSpace(chain[i]))
			if e != nil {
				break
			}
			addr = next
		}
	}
	return addr.String(), https
}
