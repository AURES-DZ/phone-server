package main

import (
	"io/fs"
	"os"
	"path/filepath"
	"testing"
)

func TestRootFSWriteReadInsideRoot(t *testing.T) {
	root := t.TempDir()
	outside := t.TempDir()
	_ = outside
	f, err := newRootFS([]string{root}, false, 1024*1024, newAuditor(filepath.Join(t.TempDir(), "audit.jsonl")), "test", "alice")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	w, err := f.Create("hello.txt")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write([]byte("data")); err != nil {
		t.Fatal(err)
	}
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	r, err := f.Open("hello.txt")
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	buf := make([]byte, 4)
	n, err := r.Read(buf)
	if err != nil || string(buf[:n]) != "data" {
		t.Fatalf("read = %q, %v", buf[:n], err)
	}
	if _, err := os.Stat(filepath.Join(root, "hello.txt")); err != nil {
		t.Fatalf("file must exist inside root: %v", err)
	}
}

func TestRootFSReadOnlyRejectsWrites(t *testing.T) {
	root := t.TempDir()
	f, err := newRootFS([]string{root}, true, 1024*1024, nil, "test", "alice")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	if _, err := f.Create("nope.txt"); err == nil {
		t.Fatal("read-only Create must fail")
	}
	if err := f.Mkdir("dir", 0755); err == nil {
		t.Fatal("read-only Mkdir must fail")
	}
	if err := f.Remove("x"); err == nil {
		t.Fatal("read-only Remove must fail")
	}
}

func TestRootFSTraversalAndSymlinkEscapeRejected(t *testing.T) {
	root := t.TempDir()
	outside := t.TempDir()
	secret := filepath.Join(outside, "secret.txt")
	if err := os.WriteFile(secret, []byte("s3cret"), 0600); err != nil {
		t.Fatal(err)
	}
	link := filepath.Join(root, "escape")
	if err := os.Symlink(outside, link); err != nil {
		t.Skipf("symlink unavailable: %v", err)
	}
	f, err := newRootFS([]string{root}, false, 1024*1024, nil, "test", "alice")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	// Symlink escape: opening through the link must fail inside os.Root.
	if file, err := f.Open("escape/secret.txt"); err == nil {
		_ = file.Close()
		t.Fatal("symlink escape must be rejected")
	}
	// Traversal is clamped inside the root by resolve()/os.Root; it must never
	// read the outside file.
	if file, err := f.Open("../secret.txt"); err == nil {
		file.Close()
		// If it opened, it resolved to <root>/secret.txt (inside), which does
		// not exist in this fixture — so success here would be a failure.
		t.Fatal("traversal must not open outside content")
	}
	_ = fs.ErrInvalid
}

func TestRootFSSizeLimit(t *testing.T) {
	root := t.TempDir()
	f, err := newRootFS([]string{root}, false, 4, nil, "test", "alice")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	w, err := f.Create("big.bin")
	if err != nil {
		t.Fatal(err)
	}
	defer w.Close()
	if _, err := w.Write([]byte("0123456789")); err == nil {
		t.Fatal("write beyond max size must fail")
	}
}
