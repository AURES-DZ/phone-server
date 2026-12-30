package main

import (
	"encoding/json"
	"os"
	"sync"
	"time"
)

// Auditor appends control-char-free JSONL events. Never pass passwords,
// verifiers, tokens or file contents to any audit method.
type Auditor struct {
	mu   sync.Mutex
	path string
}

type auditEvent struct {
	TS       string `json:"ts"`
	Event    string `json:"event"`
	Protocol string `json:"protocol,omitempty"`
	User     string `json:"user,omitempty"`
	Action   string `json:"action,omitempty"`
	Path     string `json:"path,omitempty"`
	Status   string `json:"status,omitempty"`
	Details  string `json:"details,omitempty"`
}

func newAuditor(path string) *Auditor { return &Auditor{path: path} }

func cleanAudit(s string) string {
	out := make([]rune, 0, len(s))
	for _, r := range s {
		if r < 0x20 || r == 0x7f || r == '\u2028' || r == '\u2029' {
			out = append(out, ' ')
		} else {
			out = append(out, r)
		}
	}
	if len(out) > 512 {
		out = out[:512]
	}
	return string(out)
}

func (a *Auditor) log(protocol, event, user, action, path, status, details string) {
	if a == nil || a.path == "" {
		return
	}
	e := auditEvent{
		TS:       time.Now().UTC().Format(time.RFC3339),
		Event:    cleanAudit(event),
		Protocol: cleanAudit(protocol),
		User:     cleanAudit(user),
		Action:   cleanAudit(action),
		Path:     cleanAudit(path),
		Status:   cleanAudit(status),
		Details:  cleanAudit(details),
	}
	line, err := json.Marshal(e)
	if err != nil {
		return
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	f, err := os.OpenFile(a.path, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0600)
	if err != nil {
		return
	}
	defer f.Close()
	_, _ = f.Write(append(line, '\n'))
}
