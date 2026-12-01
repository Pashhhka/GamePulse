package enrollment

import "testing"

func TestMachineIDKnownVector(t *testing.T) {
	result, err := DeriveMachineID("00112233445566778899aabbccddeeff\n")
	if err != nil || result != "de1bb75dcb7fa6a5eea3a80878c328974c986afbb74af8213a1f6afdb411c3a2" {
		t.Fatalf("machine derivation failed: %v", err)
	}
	for _, raw := range []string{"", "invalid", "00000000000000000000000000000000"} {
		if _, err := DeriveMachineID(raw); err == nil {
			t.Fatal("accepted invalid machine ID")
		}
	}
}
