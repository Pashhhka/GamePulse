package state

import (
	"encoding/base64"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestStateRoundTripAndExclusiveLock(t *testing.T) {
	parent := t.TempDir()
	path := filepath.Join(parent, "agent-a")
	first, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer first.Close()
	if duplicate, err := Open(path); err == nil {
		duplicate.Close()
		t.Fatal("data directory accepted a second lock")
	}
	second, err := Open(filepath.Join(parent, "agent-b"))
	if err != nil {
		t.Fatal(err)
	}
	defer second.Close()
	s := State{Backend: "https://example.test", AgentID: "01234567-1234-1234-1234-123456789012",
		Token: base64.RawURLEncoding.EncodeToString(make([]byte, 32))}
	if err := first.Save(s); err != nil {
		t.Fatal(err)
	}
	if info, err := os.Stat(filepath.Join(path, "state.json")); err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("unsafe credentials file permissions")
	}
	if stored, err := first.Load(); err != nil || stored != s {
		t.Fatal("credentials did not persist")
	}
	if _, err := second.Load(); !os.IsNotExist(err) {
		t.Fatal("credentials crossed agent directories")
	}
	s.Token = "rejected"
	if err := first.Save(s); err == nil {
		t.Fatal("saved invalid credentials")
	}
	if _, err := first.Load(); err != nil {
		t.Fatal("invalid replacement destroyed state")
	}
}

func TestLoadsLegacyMinecraftConfigurationAndKeepsStrictState(t *testing.T) {
	dir, err := Open(filepath.Join(t.TempDir(), "agent"))
	if err != nil {
		t.Fatal(err)
	}
	defer dir.Close()
	path := filepath.Join(dir.path, "state.json")
	old := `{"backend":"https://example.test","agentId":"01234567-1234-1234-1234-123456789012",
		"token":"` + base64.RawURLEncoding.EncodeToString(make([]byte, 32)) + `",
		"config":{"gameType":"MINECRAFT","version":1,"intervalSeconds":5,"monitoringEnabled":true,
		"runtimeType":"DOCKER","runtimeConfig":{"containerName":"paper"},"updatedAt":"2026-01-01T00:00:00Z",
		"gameConfig":{"address":"::1","port":25565,"rconEnabled":true,"rconPort":25575}}}`
	if err := os.WriteFile(path, []byte(old), 0600); err != nil {
		t.Fatal(err)
	}
	stored, err := dir.Load()
	if err != nil || stored.Config == nil || stored.Config.GameConfig == nil || stored.Config.GameConfig.Port != 25565 {
		t.Fatalf("legacy settings could not be read: %v", err)
	}
	if err := dir.Save(stored); err != nil {
		t.Fatal(err)
	}
	current, err := os.ReadFile(path)
	if err != nil || strings.Contains(string(current), "rcon") {
		t.Fatal("retired fields were retained")
	}
	bad := strings.Replace(old, "rconEnabled", "unexpected", 1)
	if err := os.WriteFile(path, []byte(bad), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := dir.Load(); err == nil {
		t.Fatal("unrecognized field was accepted")
	}
}
