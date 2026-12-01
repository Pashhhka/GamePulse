package enrollment

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"os"
	"strings"
)

// The public application ID scopes the derivation without authenticating the host.
const applicationID = "GamePulse:linux-machine-id:v1"

func MachineID() (string, error) {
	raw, err := os.ReadFile("/etc/machine-id")
	if err != nil {
		return "", errors.New("cannot read /etc/machine-id")
	}
	return DeriveMachineID(string(raw))
}

func DeriveMachineID(raw string) (string, error) {
	raw = strings.TrimSpace(raw)
	id, err := hex.DecodeString(raw)
	if err != nil || len(id) != 16 || raw != strings.ToLower(raw) || allZero(id) {
		return "", errors.New("invalid /etc/machine-id")
	}
	mac := hmac.New(sha256.New, id)
	mac.Write([]byte(applicationID))
	return hex.EncodeToString(mac.Sum(nil)), nil
}

func allZero(id []byte) bool {
	for _, value := range id {
		if value != 0 {
			return false
		}
	}
	return true
}
