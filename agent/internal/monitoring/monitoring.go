package monitoring

import (
	"context"
	"errors"
	"log/slog"
	"math/rand/v2"
	"net/http"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/collector/docker"
	"github.com/Pashhhka/GamePulse/agent/internal/collector/host"
	"github.com/Pashhhka/GamePulse/agent/internal/collector/minecraft"
	"github.com/Pashhhka/GamePulse/agent/internal/collector/systemd"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

type collectFunc func(context.Context, string, *metrics.Packet)
type sendFunc func(context.Context, metrics.Packet) error
type runtimeCollector interface {
	Collect(context.Context, string) (metrics.Runtime, metrics.RuntimeStatus, error)
}

func Run(ctx context.Context, live *config.Live, backend *client.Client, token string, log *slog.Logger) error {
	return run(ctx, live, func(work context.Context, packet metrics.Packet) error {
		return backend.SendMetrics(work, token, packet)
	}, func(settings config.Config) collectFunc {
		var runtime runtimeCollector
		if settings.RuntimeType == "SYSTEMD" {
			runtime = systemd.New()
		} else {
			runtime = docker.New()
		}
		infrastructure := collectMetrics(host.New().Collect, runtime, settings.RuntimeType, log)
		if settings.GameType == "MINECRAFT" {
			game := *settings.GameConfig
			return collectWithGame(infrastructure, func(work context.Context) (*metrics.Game, metrics.GameStatus, error) {
				return minecraft.Collect(work, game)
			}, log)
		}
		return infrastructure
	}, log)
}

type gameCollectFunc func(context.Context) (*metrics.Game, metrics.GameStatus, error)

func collectWithGame(infrastructure collectFunc, game gameCollectFunc, log *slog.Logger) collectFunc {
	return func(ctx context.Context, name string, packet *metrics.Packet) {
		var values *metrics.Game
		var status metrics.GameStatus
		ready := make(chan struct{})
		go func() {
			defer close(ready)
			var err error
			values, status, err = game(ctx)
			if err != nil {
				log.Debug("Minecraft status unavailable", "reason", err)
			}
		}()

		infrastructure(ctx, name, packet)
		<-ready
		packet.Game, packet.GameInterfaceStatus = values, status
	}
}

func collectMetrics(collectHost func(context.Context) (metrics.Host, []error), runtime runtimeCollector,
	runtimeType string, log *slog.Logger) collectFunc {
	return func(ctx context.Context, name string, packet *metrics.Packet) {
		hostMetrics, failures := collectHost(ctx)
		packet.Host = hostMetrics
		for _, err := range failures {
			log.Debug("host measurement unavailable", "reason", err)
		}

		collectCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
		defer cancel()
		runtimeMetrics, status, err := runtime.Collect(collectCtx, name)
		packet.Runtime, packet.RuntimeStatus = runtimeMetrics, status
		if err != nil {
			log.Debug("runtime measurement unavailable", "runtimeType", runtimeType, "reason", err)
		}
	}
}

func run(ctx context.Context, live *config.Live, send sendFunc, newCollector func(config.Config) collectFunc, log *slog.Logger) error {
	for ctx.Err() == nil {
		settings, work, changed := live.Snapshot()
		if work == nil {
			select {
			case <-ctx.Done():
			case <-changed:
			}
			continue
		}
		if err := monitor(work, live, settings, send, newCollector(settings), log); err != nil {
			return err
		}
	}
	return nil
}

func monitor(work context.Context, live *config.Live, settings config.Config, send sendFunc,
	collect collectFunc, log *slog.Logger) error {
	interval := time.Duration(settings.IntervalSeconds) * time.Second
	selector := settings.RuntimeConfig["containerName"]
	if settings.RuntimeType == "SYSTEMD" {
		selector = settings.RuntimeConfig["unitName"]
	}
	backoff := time.Second
	hadFailure := false
	for work.Err() == nil {
		start := time.Now()
		packet := metrics.Packet{
			ConfigVersion: settings.Version, CollectedAt: start.UTC().Truncate(time.Microsecond),
			RuntimeStatus: metrics.Unknown, GameInterfaceStatus: metrics.GameNotApplicable,
		}
		collect(work, selector, &packet)
		if work.Err() != nil {
			return nil
		}
		err := send(work, packet)
		if work.Err() != nil {
			return nil
		}
		delay := time.Until(start.Add(interval))
		var failure *client.HTTPError
		errors.As(err, &failure)
		switch {
		case err == nil:
			log.Debug("metrics accepted", "configVersion", settings.Version, "runtimeStatus", packet.RuntimeStatus)
			if hadFailure {
				log.Info("metrics delivery restored")
			}
			backoff, hadFailure = time.Second, false
		case failure != nil && failure.Status == http.StatusUnauthorized:
			return errors.New("agent access was rejected; request a new enrollment token")
		case failure != nil && failure.Status == http.StatusConflict &&
			(failure.Code == "CONFIG_VERSION_MISMATCH" || failure.Code == "MONITORING_PAUSED"):
			live.RequestRefresh(work)
			return nil
		case failure == nil || failure.Status == http.StatusTooManyRequests || failure.Status >= 500:
			if !hadFailure {
				log.Warn("metrics delivery failed", "reason", err)
			}
			hadFailure = true
			delay = max(delay, min(time.Minute, backoff+rand.N(backoff/2+1)))
			if failure != nil {
				delay = max(delay, failure.RetryAfter)
			}
			backoff = min(time.Minute, backoff*2)
		default:
			log.Debug("metrics batch rejected", "reason", err)
		}
		timer := time.NewTimer(delay)
		select {
		case <-work.Done():
			timer.Stop()
			return nil
		case <-timer.C:
		}
	}
	return nil
}
