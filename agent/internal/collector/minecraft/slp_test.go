package minecraft

import (
	"bufio"
	"bytes"
	"context"
	"errors"
	"io"
	"net"
	"strconv"
	"testing"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

func TestCollectStatusHandshakeAndPartialMeasurements(t *testing.T) {
	settings := fixture(t, func(conn net.Conn) {
		reader := bufio.NewReader(conn)
		length, err := readVarInt(reader)
		if err != nil || length != 19 {
			t.Errorf("handshake length = %d, %v", length, err)
			return
		}
		packet := make([]byte, length)
		if _, err := io.ReadFull(reader, packet); err != nil {
			t.Error(err)
			return
		}
		if !bytes.Equal(packet[:16], []byte{0, 255, 255, 255, 255, 15, 9, '1', '2', '7', '.', '0', '.', '0', '.', '1'}) ||
			packet[len(packet)-1] != 1 {
			t.Errorf("invalid handshake %v", packet)
		}
		status := make([]byte, 2)
		if _, err := io.ReadFull(reader, status); err != nil || !bytes.Equal(status, []byte{1, 0}) {
			t.Errorf("status request: %v, %v", status, err)
		}
		frame := jsonFrame(`{"players":{"online":0,"max":"bad"}}`)
		_, _ = conn.Write(append(appendVarInt(nil, int32(len(frame))), frame...))
	})
	game, status, err := Collect(t.Context(), settings)
	if err != nil || status != metrics.GameAvailable || game == nil ||
		game.PlayersOnline == nil || *game.PlayersOnline != 0 || game.PlayersMax != nil {
		t.Fatalf("game = %+v, status = %s, err = %v", game, status, err)
	}
}

func TestSLPRejectsInvalidFramesAndPlayerCounts(t *testing.T) {
	for _, frame := range [][]byte{
		{1, 2, '{', '}'}, {0, 3, '{', '}'}, jsonFrame(`null`), jsonFrame(`[]`), jsonFrame(`{}{}`),
	} {
		if _, err := parseFrame(frame); err == nil {
			t.Errorf("accepted frame %v", frame)
		}
	}
	for _, input := range []string{"-1", "2147483648", "1.0", "null", `"1"`} {
		game, err := parseFrame(jsonFrame(`{"players":{"online":` + input + `,"max":5}}`))
		if err != nil || game.PlayersOnline != nil || game.PlayersMax == nil || *game.PlayersMax != 5 {
			t.Errorf("input %s: game = %+v, err = %v", input, game, err)
		}
	}
	for _, raw := range [][]byte{{255, 255, 255, 255, 16}, {128, 128, 128, 128, 128, 1}} {
		if _, err := readVarInt(bytes.NewReader(raw)); err == nil {
			t.Errorf("accepted VarInt %v", raw)
		}
	}
}

func TestSLPLimitsAndCancellation(t *testing.T) {
	t.Run("oversized", func(t *testing.T) {
		settings := fixture(t, func(conn net.Conn) {
			_, _ = conn.Write(appendVarInt(nil, maxFrame+1))
		})
		if _, status, err := Collect(t.Context(), settings); status != metrics.GameUnavailable || err == nil {
			t.Fatalf("status = %s, err = %v", status, err)
		}
	})
	t.Run("hang", func(t *testing.T) {
		settings := fixture(t, func(conn net.Conn) { _, _ = io.Copy(io.Discard, conn) })
		if _, err := query(t.Context(), settings, 20*time.Millisecond); err == nil {
			t.Fatal("expected read deadline")
		}
	})
	t.Run("cancel after connect", func(t *testing.T) {
		connected := make(chan struct{})
		settings := fixture(t, func(conn net.Conn) {
			close(connected)
			_, _ = io.Copy(io.Discard, conn)
		})
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		go func() { <-connected; cancel() }()
		if _, status, err := Collect(ctx, settings); status != metrics.GameUnknown || !errors.Is(err, context.Canceled) {
			t.Fatalf("status = %s, err = %v", status, err)
		}
	})
}

func jsonFrame(raw string) []byte {
	return append(appendVarInt([]byte{0}, int32(len(raw))), raw...)
}

func fixture(t *testing.T, handle func(net.Conn)) config.Minecraft {
	t.Helper()
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	go func() {
		defer close(done)
		conn, err := listener.Accept()
		if err == nil {
			defer conn.Close()
			_ = conn.SetDeadline(time.Now().Add(time.Second))
			handle(conn)
		}
	}()
	t.Cleanup(func() { _ = listener.Close(); <-done })
	host, port, err := net.SplitHostPort(listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	number, err := strconv.Atoi(port)
	if err != nil {
		t.Fatal(err)
	}
	return config.Minecraft{Address: host, Port: number}
}
