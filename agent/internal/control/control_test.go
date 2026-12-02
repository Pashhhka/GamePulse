package control

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"sync/atomic"
	"testing"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/state"
)

func TestControlRetriesAppliesReportsFailureAndStopsOnUnauthorized(t *testing.T) {
	var calls atomic.Int32
	results := make(chan client.Heartbeat, 8)
	enabled := false
	initial := config.Config{Version: 1, GameType: "GENERIC", IntervalSeconds: 15, MonitoringEnabled: &enabled,
		RuntimeType: "DOCKER", RuntimeConfig: map[string]string{"containerName": "example"}, UpdatedAt: time.Now()}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/api/v1/agent/control":
			var body client.Heartbeat
			json.NewDecoder(r.Body).Decode(&body)
			results <- body
			switch calls.Add(1) {
			case 1:
				w.Header().Set("Retry-After", "8")
				w.WriteHeader(429)
			case 2:
				w.WriteHeader(503)
			case 3:
				json.NewEncoder(w).Encode(client.Control{DesiredConfigVersion: 2, MonitoringEnabled: &enabled})
			case 4, 5:
				json.NewEncoder(w).Encode(client.Control{DesiredConfigVersion: 3, MonitoringEnabled: &enabled})
			default:
				w.WriteHeader(401)
			}
		case "/api/v1/agent/config":
			if calls.Load() == 3 {
				next := initial
				next.Version = 2
				json.NewEncoder(w).Encode(next)
			} else {
				// The old response must not replace local v2, even during a pause.
				json.NewEncoder(w).Encode(initial)
			}
		}
	}))
	defer server.Close()
	dir, err := state.Open(filepath.Join(t.TempDir(), "profile"))
	if err != nil {
		t.Fatal(err)
	}
	defer dir.Close()
	s := state.State{Backend: server.URL, LocalHTTP: true, AgentID: "01234567-1234-1234-1234-123456789012",
		Token: base64.RawURLEncoding.EncodeToString(make([]byte, 32)), Config: &initial}
	if err := dir.Save(s); err != nil {
		t.Fatal(err)
	}
	backend, _ := client.New(server.URL, true)
	var delays []time.Duration
	wait := func(ctx context.Context, delay time.Duration) bool {
		delays = append(delays, delay)
		return len(delays) < 9
	}
	err = run(context.Background(), backend, dir, s, "dev", slog.New(slog.NewTextHandler(io.Discard, nil)), nil, wait)
	if err == nil || len(delays) != 5 || delays[0] != 8*time.Second || delays[1] < 2*time.Second {
		t.Fatalf("expected backoff followed by 401 stop: %v %v", err, delays)
	}
	stored, err := dir.Load()
	if err != nil || stored.Config.Version != 2 {
		t.Fatal("valid configuration was not saved")
	}
	for i := range 5 {
		data := <-results
		if i == 4 && (data.ConfigStatus != "FAILED" || *data.AppliedConfigVersion != 2) {
			t.Fatal("previous applied version and failure were not reported independently")
		}
	}
}

func TestCancelledControlReturnsWithoutRequests(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if err := Run(ctx, nil, nil, state.State{}, "dev", slog.Default(), nil); err != nil {
		t.Fatal(err)
	}
}
