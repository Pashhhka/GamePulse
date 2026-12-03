package monitoring

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"testing"
	"testing/synctest"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

func TestMonitoringAppliesIntervalsCancelsCollectionAndResumes(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		sent := make(chan metrics.Packet, 10)
		collecting := make(chan struct{}, 1)
		finished := make(chan error, 1)
		go func() {
			finished <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				sent <- packet
				return nil
			}, func(config.Config) collectFunc {
				return func(work context.Context, name string, p *metrics.Packet) {
					if name == "blocking" {
						collecting <- struct{}{}
						<-work.Done()
					}
					zero := uint64(0)
					p.Host.MemoryUsedBytes = &zero
				}
			}, quietLog())
		}()

		synctest.Wait()
		if len(sent) != 0 {
			t.Fatal("unconfirmed config produced a packet")
		}
		live.Apply(settings(1, 5, true, "first"))
		first, second := <-sent, <-sent
		if second.CollectedAt.Sub(first.CollectedAt) != 5*time.Second || *second.Host.MemoryUsedBytes != 0 {
			t.Fatalf("unexpected cadence or measurement: %+v, %+v", first, second)
		}
		live.Apply(settings(2, 7, true, "blocking"))
		<-collecting
		live.Apply(settings(3, 7, false, "blocking"))
		synctest.Wait()
		if len(sent) != 0 {
			t.Fatal("paused or canceled collection sent a packet")
		}
		live.Apply(settings(4, 7, true, "replacement"))
		next, last := <-sent, <-sent
		if next.ConfigVersion != 4 || last.CollectedAt.Sub(next.CollectedAt) != 7*time.Second {
			t.Fatalf("configuration did not change: %+v, %+v", next, last)
		}
		cancel()
		if err := <-finished; err != nil {
			t.Fatal(err)
		}
	})
}

func TestMonitoringBackoffUsesNewMeasurementsAndConflictRequestsRefresh(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		live.Apply(settings(1, 5, true, "first"))
		var packets []metrics.Packet
		finished := make(chan error, 1)
		go func() {
			finished <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				packets = append(packets, packet)
				switch len(packets) {
				case 1:
					return &client.HTTPError{Status: 429, RetryAfter: 8 * time.Second}
				case 2:
					return &client.HTTPError{Status: 409, Code: "CONFIG_VERSION_MISMATCH"}
				default:
					return &client.HTTPError{Status: http.StatusUnauthorized}
				}
			}, func(config.Config) collectFunc { return func(context.Context, string, *metrics.Packet) {} }, quietLog())
		}()
		<-live.Refresh()
		synctest.Wait()
		if len(packets) != 2 || packets[1].CollectedAt.Sub(packets[0].CollectedAt) != 8*time.Second {
			t.Fatalf("expected two fresh packets with Retry-After: %+v", packets)
		}
		live.Apply(settings(2, 5, true, "updated"))
		if err := <-finished; err == nil {
			t.Fatal("revoked credentials did not stop monitoring")
		}
	})
}

func TestSystemdConfigUsesUnitNameAndKeepsHostMetricsOnRuntimeFailure(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		cfg := settings(1, 5, true, "unused")
		cfg.RuntimeType = "SYSTEMD"
		cfg.RuntimeConfig = map[string]string{"unitName": "game@survival.service"}
		live.Apply(cfg)

		received := make(chan metrics.Packet, 1)
		done := make(chan error, 1)
		go func() {
			done <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				received <- packet
				return nil
			}, func(cfg config.Config) collectFunc {
				if cfg.RuntimeType != "SYSTEMD" {
					t.Errorf("collector selection received %s", cfg.RuntimeType)
				}
				return collectMetrics(func(context.Context) (metrics.Host, []error) {
					value := uint64(4096)
					return metrics.Host{MemoryUsedBytes: &value}, nil
				}, runtimeFunc(func(work context.Context, selector string) (metrics.Runtime, metrics.RuntimeStatus, error) {
					if selector != "game@survival.service" {
						t.Errorf("unexpected unit selector %q", selector)
					}
					<-work.Done()
					return metrics.Runtime{}, metrics.Unknown, work.Err()
				}), cfg.RuntimeType, quietLog())
			}, quietLog())
		}()
		packet := <-received
		if packet.Host.MemoryUsedBytes == nil || *packet.Host.MemoryUsedBytes != 4096 ||
			packet.Runtime.CPUUsage != nil || packet.RuntimeStatus != metrics.Unknown ||
			packet.GameInterfaceStatus != "NOT_APPLICABLE" {
			t.Fatalf("incorrect partial packet: %+v", packet)
		}
		cancel()
		if err := <-done; err != nil {
			t.Fatal(err)
		}
	})
}

type runtimeFunc func(context.Context, string) (metrics.Runtime, metrics.RuntimeStatus, error)

func (f runtimeFunc) Collect(ctx context.Context, selector string) (metrics.Runtime, metrics.RuntimeStatus, error) {
	return f(ctx, selector)
}

func settings(version, interval int, enabled bool, name string) config.Config {
	return config.Config{Version: version, IntervalSeconds: interval, MonitoringEnabled: &enabled,
		GameType: "GENERIC", RuntimeType: "DOCKER", RuntimeConfig: map[string]string{"containerName": name}}
}

func quietLog() *slog.Logger { return slog.New(slog.NewTextHandler(io.Discard, nil)) }

func TestMinecraftFailurePreservesInfrastructureAndCanceledVersionIsNotSent(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		sent := make(chan metrics.Packet, 1)
		started := make(chan struct{})
		done := make(chan error, 1)
		go func() {
			done <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				sent <- packet
				return nil
			}, func(cfg config.Config) collectFunc {
				return collectWithGame(func(_ context.Context, _ string, packet *metrics.Packet) {
					memory := uint64(4096)
					packet.Runtime.MemoryUsedBytes = &memory
					packet.RuntimeStatus = metrics.Running
				}, func(work context.Context) (*metrics.Game, metrics.GameStatus, error) {
					if cfg.Version == 1 {
						close(started)
						<-work.Done()
						return nil, metrics.GameUnknown, work.Err()
					}
					return nil, metrics.GameUnavailable, errors.New("fixture offline")
				}, quietLog())
			}, quietLog())
		}()
		cfg := settings(1, 5, true, "paper")
		cfg.GameType = "MINECRAFT"
		cfg.GameConfig = &config.Minecraft{Address: "127.0.0.1", Port: 25565}
		live.Apply(cfg)
		<-started
		cfg.Version = 2
		live.Apply(cfg)
		packet := <-sent
		if packet.ConfigVersion != 2 || packet.GameInterfaceStatus != metrics.GameUnavailable ||
			packet.Game != nil || packet.RuntimeStatus != metrics.Running ||
			packet.Runtime.MemoryUsedBytes == nil || *packet.Runtime.MemoryUsedBytes != 4096 {
			t.Fatalf("incorrect packet after version change: %+v", packet)
		}
		cancel()
		if err := <-done; err != nil {
			t.Fatal(err)
		}
	})
}
