package main

import (
	"path/filepath"
	"testing"
)

func TestValidPort(t *testing.T) {
	for _, p := range []int{2121, 8443, 1024, 65535, 50000} {
		if !validPort(p) {
			t.Errorf("port %d should be valid", p)
		}
	}
	for _, p := range []int{21, 80, 443, 990, 8080, 8800, 8801, 8022, 1023, 65536, 0, -1} {
		if validPort(p) {
			t.Errorf("port %d should be invalid", p)
		}
	}
}

func TestConfigValidate(t *testing.T) {
	dir := t.TempDir()
	users := filepath.Join(dir, "users.json")
	cert := filepath.Join(dir, "tls.crt")
	key := filepath.Join(dir, "tls.key")
	audit := filepath.Join(dir, "audit.jsonl")

	ok := &Config{BindHost: "127.0.0.1", FTPPort: 2121, FTPEnabled: true, WebDAVEnabled: true, WebDAVPort: 8443, PassiveMin: 50000, PassiveMax: 50100, Roots: []string{dir}, UsersFile: users, CertFile: cert, KeyFile: key, AuditFile: audit}
	if err := ok.validate(); err != nil {
		t.Fatalf("valid config rejected: %v", err)
	}

	cases := []struct {
		name string
		c    *Config
	}{
		{"ftp-port-below-1024", &Config{FTPPort: 21, FTPEnabled: true, Roots: []string{dir}, UsersFile: users, CertFile: cert, KeyFile: key, AuditFile: audit}},
		{"reserved-port", &Config{FTPPort: 8080, FTPEnabled: true, Roots: []string{dir}, UsersFile: users, CertFile: cert, KeyFile: key, AuditFile: audit}},
		{"passive-range-too-wide", &Config{FTPEnabled: true, FTPPort: 2121, PassiveMin: 1024, PassiveMax: 100000, Roots: []string{dir}, UsersFile: users, CertFile: cert, KeyFile: key, AuditFile: audit}},
		{"empty-roots", &Config{FTPEnabled: true, FTPPort: 2121, Roots: []string{}, UsersFile: users, CertFile: cert, KeyFile: key, AuditFile: audit}},
		{"missing-users-file", &Config{FTPEnabled: true, FTPPort: 2121, Roots: []string{dir}, CertFile: cert, KeyFile: key, AuditFile: audit}},
	}
	for _, c := range cases {
		if err := c.c.validate(); err == nil {
			t.Errorf("%s: expected validation error", c.name)
		}
	}
}
