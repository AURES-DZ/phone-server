package main

import (
	"encoding/json"
	"fmt"
	"os"
	"strings"
)

// Config is written by the Android hub (no secrets); users and TLS keys live in
// separate 0600 files.
type Config struct {
	BindHost      string   `json:"bind_host"`
	FTPPort       int      `json:"ftp_port"`
	FTPEnabled    bool     `json:"ftp_enabled"`
	PlainFTP      bool     `json:"plain_ftp"`
	WebDAVEnabled bool     `json:"webdav_enabled"`
	WebDAVPort    int      `json:"webdav_port"`
	PassiveMin    int      `json:"passive_min"`
	PassiveMax    int      `json:"passive_max"`
	ReadOnly      bool     `json:"read_only"`
	Roots         []string `json:"roots"`
	UsersFile     string   `json:"users_file"`
	CertFile      string   `json:"cert_file"`
	KeyFile       string   `json:"key_file"`
	AuditFile     string   `json:"audit_file"`
	MaxFileSizeMB int      `json:"max_file_size_mb"`
}

var reservedPorts = map[int]bool{8080: true, 8800: true, 8801: true, 8022: true}

func validPort(p int) bool { return p >= 1024 && p <= 65535 && !reservedPorts[p] }

func loadConfig(path string) (*Config, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var c Config
	if err := json.Unmarshal(data, &c); err != nil {
		return nil, err
	}
	if err := c.validate(); err != nil {
		return nil, err
	}
	return &c, nil
}

func (c *Config) validate() error {
	if c.BindHost == "" {
		c.BindHost = "127.0.0.1"
	}
	if c.PassiveMin == 0 {
		c.PassiveMin = 50000
	}
	if c.PassiveMax == 0 {
		c.PassiveMax = 50100
	}
	if c.MaxFileSizeMB <= 0 {
		c.MaxFileSizeMB = 256
	}
	if c.PassiveMin < 1024 || c.PassiveMax > 65535 || c.PassiveMin > c.PassiveMax || c.PassiveMax-c.PassiveMin+1 > 200 {
		return fmt.Errorf("invalid passive port range %d-%d", c.PassiveMin, c.PassiveMax)
	}
	if (c.FTPEnabled || c.PlainFTP) && !validPort(c.FTPPort) {
		return fmt.Errorf("invalid FTP port %d", c.FTPPort)
	}
	if c.WebDAVEnabled && !validPort(c.WebDAVPort) {
		return fmt.Errorf("invalid WebDAV port %d", c.WebDAVPort)
	}
	if (c.FTPEnabled || c.PlainFTP) && c.WebDAVEnabled && c.FTPPort == c.WebDAVPort {
		return fmt.Errorf("FTP and WebDAV cannot share port %d", c.FTPPort)
	}
	if len(c.Roots) == 0 {
		return fmt.Errorf("at least one root is required")
	}
	for _, root := range c.Roots {
		if root == "" || strings.ContainsAny(root, "\x00") {
			return fmt.Errorf("invalid root")
		}
	}
	if c.UsersFile == "" || c.CertFile == "" || c.KeyFile == "" || c.AuditFile == "" {
		return fmt.Errorf("users, cert, key and audit paths are required")
	}
	return nil
}
