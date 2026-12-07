package opencode

import (
	"io"
	"net"
	"net/http"
	"sync"
	"time"
)

var (
	proxyOnce sync.Once
	proxyAddr string
)

// localDNSProxyAddr starts a lightweight loopback HTTP/CONNECT proxy backed by Go's androiddns resolver
// so glibc binaries (like opencode/Bun) on Android can reach external HTTPS hosts without /etc/resolv.conf.
func localDNSProxyAddr() string {
	proxyOnce.Do(func() {
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return
		}
		proxyAddr = "http://" + ln.Addr().String()
		srv := &http.Server{
			Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.Method == http.MethodConnect {
					handleConnect(w, r)
					return
				}
				http.Error(w, "CONNECT only", http.StatusMethodNotAllowed)
			}),
		}
		go func() { _ = srv.Serve(ln) }()
	})
	return proxyAddr
}

func handleConnect(w http.ResponseWriter, r *http.Request) {
	dst, err := net.DialTimeout("tcp", r.Host, 15*time.Second)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadGateway)
		return
	}
	hj, ok := w.(http.Hijacker)
	if !ok {
		_ = dst.Close()
		http.Error(w, "hijack unsupported", http.StatusInternalServerError)
		return
	}
	src, _, err := hj.Hijack()
	if err != nil {
		_ = dst.Close()
		return
	}
	_, _ = src.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
	go func() {
		_, _ = io.Copy(dst, src)
		_ = dst.Close()
	}()
	go func() {
		_, _ = io.Copy(src, dst)
		_ = src.Close()
	}()
}
