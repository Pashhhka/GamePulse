package state

import (
	"encoding/base64"
	"os"
	"path/filepath"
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
