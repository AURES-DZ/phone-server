// Package main: Phone Server file transfer daemon (REQ-20261230-011).
//
// The full daemon (FTPS, optional plaintext FTP, WebDAV over HTTPS, PBKDF2 user
// verifiers, TLS and audit log) is implemented in later T2 slices; this stub keeps
// the native build wiring exercised for the module so CI can compile it.
package main

import (
	"os"
)

func main() {
	os.Stderr.WriteString("filetransfer daemon stub (full daemon lands in a later slice)\n")
}
