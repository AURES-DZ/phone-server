// Package main: Phone Server file transfer daemon (REQ-20261230-011).
//
// Runs when the File Transfer hub is enabled and at least one of FTPS/plain
// FTP/WebDAV is on. Listens on unprivileged ports (>=1024), never opens WAN
// ports. Users are verified against PBKDF2-HMAC-SHA256 verifiers in a 0600
// JSON file (reloaded per request, so rotation/revocation is instant).
// Filesystem access is sandboxed via os.Root under configured roots; audit is
// control-char-free JSONL without secrets or file contents.
package main

import (
	"crypto/tls"
	"flag"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	ftpserver "github.com/fclairamb/ftpserverlib"
)

func main() {
	cfgPath := flag.String("config", "", "path to filetransfer config JSON")
	flag.Parse()
	if *cfgPath == "" {
		slog.Error("config path required (--config)")
		os.Exit(2)
	}

	cfg, err := loadConfig(*cfgPath)
	if err != nil {
		slog.Error("load config", slog.String("err", err.Error()))
		os.Exit(2)
	}

	store := &userStore{path: cfg.UsersFile}
	audit := newAuditor(cfg.AuditFile)

	// TLS cert: self-signed ECDSA P-256 on first start; shown via fingerprint
	// in the dashboard so the first connection can be verified.
	cert, err := selfSignedCert(cfg.CertFile, cfg.KeyFile)
	if err != nil {
		slog.Error("tls cert", slog.String("err", err.Error()))
		os.Exit(2)
	}

	var ftpSrv *ftpserver.FtpServer
	var wdSrv *http.Server

	// A single FTP listener on FTPPort: mandatory AUTH TLS by default, or
	// ClearOrEncrypted when plaintext FTP was explicitly acknowledged.
	if cfg.FTPEnabled || cfg.PlainFTP {
		d, err := newDriver(cfg, store, audit, cert)
		if err != nil {
			slog.Error("ftps driver", slog.String("err", err.Error()))
			os.Exit(2)
		}
		ftpSrv = ftpserver.NewFtpServer(d)
		ftpSrv.Logger = slog.Default()
		go func() {
			if err := ftpSrv.ListenAndServe(); err != nil {
				slog.Error("ftps serve", slog.String("err", err.Error()))
			}
		}()
		if cfg.PlainFTP {
			slog.Warn("plaintext ftp allowed on same listener (passwords unencrypted unless AUTH TLS)", slog.String("addr", net.JoinHostPort(cfg.BindHost, strconv.Itoa(cfg.FTPPort))))
		} else {
			slog.Info("ftps listening", slog.String("addr", net.JoinHostPort(cfg.BindHost, strconv.Itoa(cfg.FTPPort))))
		}
	}
	if cfg.WebDAVEnabled {
		h, err := newWebDAVHandler(cfg, store, audit)
		if err != nil {
			slog.Error("webdav handler", slog.String("err", err.Error()))
			os.Exit(2)
		}
		wdSrv = &http.Server{
			Addr:              net.JoinHostPort(cfg.BindHost, strconv.Itoa(cfg.WebDAVPort)),
			Handler:           h,
			ReadHeaderTimeout: 10 * time.Second,
			TLSConfig: &tls.Config{
				Certificates: []tls.Certificate{cert},
				MinVersion:   tls.VersionTLS12,
			},
		}
		go func() {
			if err := wdSrv.ListenAndServeTLS("", ""); err != nil && err != http.ErrServerClosed {
				slog.Error("webdav serve", slog.String("err", err.Error()))
			}
		}()
		slog.Info("webdav https listening", slog.String("addr", net.JoinHostPort(cfg.BindHost, strconv.Itoa(cfg.WebDAVPort))))
	}

	if !cfg.FTPEnabled && !cfg.PlainFTP && !cfg.WebDAVEnabled {
		slog.Info("no protocol enabled; daemon idle")
	}

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGTERM, syscall.SIGINT)
	<-stop
	if ftpSrv != nil {
		_ = ftpSrv.Stop()
	}
	if wdSrv != nil {
		_ = wdSrv.Close()
	}
}
