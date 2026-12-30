package main

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"strings"
)

const pbkdf2Iterations = 120000
const pbkdf2KeyLen = 32

// userVerifier is the on-disk verifier written by the Android hub
// (FileTransferCore.usersJson) and understood by this daemon:
//
//	{"users":[{"name":..,"salt":<hex>,"hash":<hex>,"iterations":120000,"readOnly":false}]}
//
// A legacy bare JSON array with base64 salt/hash and "read_only" is also
// accepted so files produced by early drafts keep working.
type userVerifier struct {
	Name        string `json:"name"`
	Salt        string `json:"salt"` // hex (Kotlin) or base64 (legacy)
	Hash        string `json:"hash"` // hex (Kotlin) or base64 (legacy)
	Iterations  int    `json:"iterations"`
	ReadOnly    bool   `json:"readOnly"`
	ReadOnlyAlt bool   `json:"read_only,omitempty"`
	CreatedAt   string `json:"created_at,omitempty"`
}

func (u userVerifier) readOnly() bool { return u.ReadOnly || u.ReadOnlyAlt }

type userStore struct {
	path string
}

// decodeVerifierBytes decodes a salt/hash field. The Kotlin hub writes hex
// (salt 32 hex chars / 16 bytes, hash 64 hex chars / 32 bytes); legacy drafts
// wrote base64. Hex strings of those exact lengths are decoded as hex first;
// anything else falls back to base64 (standard or raw, padded or not).
func decodeVerifierBytes(s string) ([]byte, error) {
	s = strings.TrimSpace(s)
	if s == "" {
		return nil, fmt.Errorf("empty verifier field")
	}
	if (len(s) == 32 || len(s) == 64) && isHexString(s) {
		b, err := hex.DecodeString(s)
		if err == nil {
			return b, nil
		}
	}
	if b, err := base64.StdEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	if b, err := base64.RawStdEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	// Last resort: generic even-length hex.
	if len(s)%2 == 0 && isHexString(s) {
		return hex.DecodeString(s)
	}
	return nil, fmt.Errorf("invalid verifier encoding")
}

func isHexString(s string) bool {
	for _, r := range s {
		switch {
		case r >= '0' && r <= '9', r >= 'a' && r <= 'f', r >= 'A' && r <= 'F':
		default:
			return false
		}
	}
	return len(s) > 0
}

func loadUsers(data []byte) ([]userVerifier, error) {
	trimmed := strings.TrimSpace(string(data))
	if strings.HasPrefix(trimmed, "{") {
		var wrapper struct {
			Users []userVerifier `json:"users"`
		}
		if err := json.Unmarshal(data, &wrapper); err != nil {
			return nil, err
		}
		return wrapper.Users, nil
	}
	var users []userVerifier
	if err := json.Unmarshal(data, &users); err != nil {
		return nil, err
	}
	return users, nil
}

// Verify reloads the 0600 verifier file on every login so rotation/revocation
// takes effect immediately without restarting the daemon.
func (s *userStore) Verify(name, pass string) (bool, bool, error) {
	name = strings.TrimSpace(name)
	lower := strings.ToLower(name)
	if name == "" || pass == "" || lower == "anonymous" || lower == "ftp" {
		return false, false, fmt.Errorf("anonymous login not allowed")
	}
	data, err := os.ReadFile(s.path)
	if err != nil {
		return false, false, err
	}
	users, err := loadUsers(data)
	if err != nil {
		return false, false, err
	}
	for _, u := range users {
		if subtle.ConstantTimeCompare([]byte(u.Name), []byte(name)) != 1 {
			continue
		}
		salt, err := decodeVerifierBytes(u.Salt)
		if err != nil {
			return false, false, err
		}
		want, err := decodeVerifierBytes(u.Hash)
		if err != nil || len(want) != pbkdf2KeyLen {
			return false, false, fmt.Errorf("invalid verifier")
		}
		iter := u.Iterations
		if iter <= 0 {
			iter = pbkdf2Iterations
		}
		if iter > 1000000 {
			return false, false, fmt.Errorf("invalid iteration count")
		}
		got := pbkdf2SHA256([]byte(pass), salt, iter, pbkdf2KeyLen)
		return subtle.ConstantTimeCompare(got, want) == 1, u.readOnly(), nil
	}
	return false, false, nil
}

// pbkdf2SHA256 implements RFC 2898 PBKDF2 with HMAC-SHA256 using only stdlib.
func pbkdf2SHA256(password, salt []byte, iter, keyLen int) []byte {
	mac := hmac.New(sha256.New, password)
	hLen := mac.Size()
	blocks := (keyLen + hLen - 1) / hLen
	out := make([]byte, 0, blocks*hLen)
	var counter [4]byte
	for block := 1; block <= blocks; block++ {
		counter[0] = byte(block >> 24)
		counter[1] = byte(block >> 16)
		counter[2] = byte(block >> 8)
		counter[3] = byte(block)
		mac.Reset()
		mac.Write(salt)
		mac.Write(counter[:])
		u := mac.Sum(nil)
		t := append([]byte(nil), u...)
		for i := 1; i < iter; i++ {
			mac.Reset()
			mac.Write(u)
			u = mac.Sum(nil)
			for j := range t {
				t[j] ^= u[j]
			}
		}
		out = append(out, t...)
	}
	return out[:keyLen]
}

// makeVerifier builds a Kotlin-compatible hex verifier with a fresh
// cryptographically random 16-byte salt. Used by tests; the Android hub
// builds the same format via FileTransferCore.makeUser.
func makeVerifier(name, pass string, readOnly bool) (userVerifier, error) {
	salt := make([]byte, 16)
	if _, err := rand.Read(salt); err != nil {
		return userVerifier{}, err
	}
	sum := pbkdf2SHA256([]byte(pass), salt, pbkdf2Iterations, pbkdf2KeyLen)
	return userVerifier{
		Name: name, Salt: hex.EncodeToString(salt),
		Hash: hex.EncodeToString(sum), Iterations: pbkdf2Iterations,
		ReadOnly: readOnly,
	}, nil
}
