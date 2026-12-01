package client

import (
	"context"
	"crypto/x509"
	"errors"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

func TestBackendOrigin(t *testing.T) {
	for _, origin := range []string{"http://localhost", "http://127.1", "http://2130706433",
		"http://127.0.0.1.evil", "http://192.0.2.5", "https://user@localhost", "https://localhost/?", "https://localhost/api/v1"} {
		if _, err := New(origin, true); err == nil {
			t.Fatalf("accepted invalid origin %s", origin)
		}
	}
	if _, err := New("http://127.0.0.1", false); err == nil {
		t.Fatal("accepted HTTP without opt-in")
	}
	if _, err := New("http://[::1]:8080", true); err != nil {
		t.Fatal(err)
	}
}

func TestTLSAndUntrustedCertificate(t *testing.T) {
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte(`{"desiredConfigVersion":1,"monitoringEnabled":true}`))
	}))
	defer server.Close()

	c, err := New(server.URL, false)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := c.Control(context.Background(), "fixture", Heartbeat{}); !errors.Is(err, ErrNetwork) {
		t.Fatalf("untrusted TLS: %v", err)
	}
	pool := x509.NewCertPool()
	pool.AddCert(server.Certificate())
	transport := c.http.Transport.(*http.Transport)
	transport.TLSClientConfig = server.Client().Transport.(*http.Transport).TLSClientConfig.Clone()
	transport.TLSClientConfig.RootCAs = pool
	if response, err := c.Control(context.Background(), "fixture", Heartbeat{}); err != nil || response.DesiredConfigVersion != 1 {
		t.Fatalf("trusted TLS control failed: %v", err)
	}
}

func TestRedirectIsNeverFollowed(t *testing.T) {
	var hits atomic.Int32
	destination := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits.Add(1)
	}))
	defer destination.Close()
	origin := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, destination.URL, http.StatusTemporaryRedirect)
	}))
	defer origin.Close()
	c, _ := New(origin.URL, true)
	_, err := c.Enroll(context.Background(), "fixture", "machine", "dev")
	var status *HTTPError
	if !errors.As(err, &status) || status.Status != 307 || hits.Load() != 0 {
		t.Fatalf("unexpected redirect behavior: %v", err)
	}
}

func TestMalformedReplyAndRetryAfter(t *testing.T) {
	for _, test := range []struct {
		status int
		reply  string
	}{
		{200, "{}"}, {200, `{"desiredConfigVersion":1,"monitoringEnabled":true} {}`}, {429, "fixture"},
	} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Retry-After", "123")
			w.WriteHeader(test.status)
			w.Write([]byte(test.reply))
		}))
		c, _ := New(server.URL, true)
		_, err := c.Control(context.Background(), "fixture", Heartbeat{})
		server.Close()
		if test.status == 429 {
			var status *HTTPError
			if !errors.As(err, &status) || status.RetryAfter != time.Minute {
				t.Fatalf("rate limit: %v", err)
			}
		} else if !errors.Is(err, ErrResponse) {
			t.Fatalf("malformed reply: %v", err)
		}
	}
}

func TestRequestTimeout(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		<-r.Context().Done()
	}))
	defer server.Close()
	c, _ := New(server.URL, true)
	c.http.Timeout = 20 * time.Millisecond
	if _, err := c.Config(context.Background(), "fixture"); !errors.Is(err, ErrNetwork) {
		t.Fatalf("timeout not classified as a network failure: %v", err)
	}
}
