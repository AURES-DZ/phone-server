package main

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestPBKDF2VerifyRoundTrip(t *testing.T) {
	u, err := makeVerifier("alice", "Str0ng-Passw0rd!", false)
	if err != nil {
		t.Fatalf("makeVerifier: %v", err)
	}
	salt, err := hex.DecodeString(u.Salt)
	if err != nil {
		t.Fatalf("salt decode: %v", err)
	}
	want, err := hex.DecodeString(u.Hash)
	if err != nil {
		t.Fatalf("hash decode: %v", err)
	}
	if len(want) != 32 {
		t.Fatalf("hash len %d", len(want))
	}
	got := pbkdf2SHA256([]byte("Str0ng-Passw0rd!"), salt, u.Iterations, 32)
	if !constantTimeEqual(got, want) {
		t.Fatal("correct password should verify")
	}
	if constantTimeEqual(pbkdf2SHA256([]byte("wrong"), salt, u.Iterations, 32), want) {
		t.Fatal("wrong password must not verify")
	}
	if u.Iterations != pbkdf2Iterations {
		t.Fatalf("iterations mismatch: %d", u.Iterations)
	}
	if u.Name != "alice" {
		t.Fatal("name mismatch")
	}
}

// The Android hub (FileTransferCore.usersJson) writes
// {"users":[{"name","salt"(hex),"hash"(hex),"iterations","readOnly"}]}.
// The daemon must accept exactly that, reject wrong passwords and anon.
func TestVerifyAcceptsKotlinWrapperHex(t *testing.T) {
	u, err := makeVerifier("bob", "Correct-Horse-42!", true)
	if err != nil {
		t.Fatal(err)
	}
	data, err := json.Marshal(map[string]any{"users": []userVerifier{u}})
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(t.TempDir(), "users.json")
	if err := os.WriteFile(path, data, 0600); err != nil {
		t.Fatal(err)
	}
	store := &userStore{path: path}
	ok, ro, err := store.Verify("bob", "Correct-Horse-42!")
	if err != nil || !ok || !ro {
		t.Fatalf("expected ok/readOnly, got ok=%v ro=%v err=%v", ok, ro, err)
	}
	if ok2, _, _ := mustVerify(store, "bob", "wrong-password"); ok2 {
		t.Fatal("wrong password must be rejected")
	}
	if _, _, err := store.Verify("anonymous", "anything12"); err == nil {
		t.Fatal("anonymous must be rejected")
	}
	if _, _, err := store.Verify("ANONYMOUS", "anything12"); err == nil {
		t.Fatal("ANONYMOUS (any case) must be rejected")
	}
	if _, _, err := store.Verify("ftp", "anything12"); err == nil {
		t.Fatal("ftp reserved name must be rejected")
	}
	if ok3, _, _ := mustVerify(store, "mallory", "Correct-Horse-42!"); ok3 {
		t.Fatal("unknown user must be rejected")
	}
}

func mustVerify(s *userStore, name, pass string) (bool, bool, error) { return s.Verify(name, pass) }

// Legacy drafts wrote a bare array with base64 salt/hash and read_only.
func TestVerifyAcceptsLegacyBase64Array(t *testing.T) {
	salt := []byte("legacy-salt-1234")
	hash := pbkdf2SHA256([]byte("Legacy-Pass-99!"), salt, pbkdf2Iterations, 32)
	legacy := map[string]any{
		"name": "carol", "salt": base64.StdEncoding.EncodeToString(salt),
		"hash":       base64.StdEncoding.EncodeToString(hash),
		"iterations": pbkdf2Iterations, "read_only": true,
	}
	data, err := json.Marshal([]map[string]any{legacy})
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(t.TempDir(), "users.json")
	if err := os.WriteFile(path, data, 0600); err != nil {
		t.Fatal(err)
	}
	store := &userStore{path: path}
	ok, ro, err := store.Verify("carol", "Legacy-Pass-99!")
	if err != nil || !ok || !ro {
		t.Fatalf("legacy verify failed ok=%v ro=%v err=%v", ok, ro, err)
	}
}

func constantTimeEqual(a, b []byte) bool {
	if len(a) != len(b) {
		return false
	}
	var diff byte
	for i := range a {
		diff |= a[i] ^ b[i]
	}
	return diff == 0
}
