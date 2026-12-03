package minecraft

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"net"
	"strconv"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

const maxFrame = 128 << 10
const statusTimeout = 2 * time.Second

func Collect(ctx context.Context, settings config.Minecraft) (*metrics.Game, metrics.GameStatus, error) {
	game, err := query(ctx, settings, statusTimeout)
	if ctx.Err() != nil {
		return nil, metrics.GameUnknown, ctx.Err()
	}
	if err != nil {
		return nil, metrics.GameUnavailable, err
	}
	return game, metrics.GameAvailable, nil
}

func query(parent context.Context, settings config.Minecraft, timeout time.Duration) (*metrics.Game, error) {
	ctx, cancel := context.WithTimeout(parent, timeout)
	defer cancel()
	deadline, _ := ctx.Deadline()
	address := net.JoinHostPort(settings.Address, strconv.Itoa(settings.Port))
	var dialer net.Dialer
	conn, err := dialer.DialContext(ctx, "tcp", address)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	stop := context.AfterFunc(ctx, func() { _ = conn.Close() })
	defer stop()
	if err := conn.SetDeadline(deadline); err != nil {
		return nil, err
	}

	payload := appendVarInt([]byte{0}, -1)
	payload = appendVarInt(payload, int32(len(settings.Address)))
	payload = append(payload, settings.Address...)
	payload = binary.BigEndian.AppendUint16(payload, uint16(settings.Port))
	payload = append(payload, 1)
	request := appendVarInt(nil, int32(len(payload)))
	request = append(request, payload...)
	request = append(request, 1, 0)
	if _, err := conn.Write(request); err != nil {
		return nil, err
	}

	reader := bufio.NewReader(conn)
	size, err := readVarInt(reader)
	if err != nil || size < 2 || size > maxFrame {
		return nil, errors.New("invalid Minecraft status frame length")
	}
	frame := make([]byte, size)
	if _, err := io.ReadFull(reader, frame); err != nil {
		return nil, err
	}
	return parseFrame(frame)
}

func parseFrame(frame []byte) (*metrics.Game, error) {
	body := bytes.NewReader(frame)
	packetID, err := readVarInt(body)
	if err != nil || packetID != 0 {
		return nil, errors.New("invalid Minecraft status packet ID")
	}
	length, err := readVarInt(body)
	if err != nil || int(length) != body.Len() {
		return nil, errors.New("invalid Minecraft status JSON length")
	}
	var status map[string]json.RawMessage
	if err := json.Unmarshal(frame[len(frame)-body.Len():], &status); err != nil || status == nil {
		return nil, errors.New("invalid Minecraft status JSON")
	}

	var players map[string]json.RawMessage
	_ = json.Unmarshal(status["players"], &players)
	return &metrics.Game{
		PlayersOnline: count(players["online"]),
		PlayersMax:    count(players["max"]),
	}, nil
}

func count(value json.RawMessage) *int32 {
	var count *int32
	if err := json.Unmarshal(value, &count); err != nil || count == nil || *count < 0 {
		return nil
	}
	return count
}

func appendVarInt(dst []byte, value int32) []byte {
	unsigned := uint32(value)
	for unsigned >= 0x80 {
		dst = append(dst, byte(unsigned)|0x80)
		unsigned >>= 7
	}
	return append(dst, byte(unsigned))
}

func readVarInt(reader io.ByteReader) (int32, error) {
	var value uint32
	for shift := 0; shift <= 28; shift += 7 {
		part, err := reader.ReadByte()
		if err != nil {
			return 0, err
		}
		if shift == 28 && part > 0x0f {
			return 0, errors.New("Minecraft VarInt exceeds 32 bits")
		}
		value |= uint32(part&0x7f) << shift
		if part&0x80 == 0 {
			return int32(value), nil
		}
	}
	return 0, errors.New("Minecraft VarInt exceeds five bytes")
}
