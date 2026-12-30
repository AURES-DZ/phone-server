package main

import (
	"crypto/tls"
	"errors"
	"log/slog"
	"net"
	"net/http"
	"strconv"

	ftpserver "github.com/fclairamb/ftpserverlib"
	"golang.org/x/net/webdav"
)

var errAuthFailed = errors.New("authentication failed")

// driver bridges ftpserver.MainDriver + ClientDriver (afero.Fs).
type driver struct {
	cfg   *Config
	store *userStore
	tls   *tls.Config
	audit *Auditor
	set   *rootSet
}

func newDriver(cfg *Config, store *userStore, audit *Auditor, cert tls.Certificate) (*driver, error) {
	set, err := openRootSet(cfg.Roots)
	if err != nil {
		return nil, err
	}
	tlsCfg := &tls.Config{
		Certificates: []tls.Certificate{cert},
		ClientAuth:   tls.NoClientCert,
		MinVersion:   tls.VersionTLS12,
	}
	return &driver{cfg: cfg, store: store, tls: tlsCfg, audit: audit, set: set}, nil
}

func (d *driver) GetSettings() (*ftpserver.Settings, error) {
	settings := &ftpserver.Settings{
		ListenAddr:                      net.JoinHostPort(d.cfg.BindHost, strconv.Itoa(d.cfg.FTPPort)),
		Banner:                          "Phone Server File Transfer ready",
		PassiveTransferPortRange:        &rangeGetter{min: d.cfg.PassiveMin, max: d.cfg.PassiveMax},
		IdleTimeout:                     300,
		ConnectionTimeout:               60,
		DisableActiveMode:               true,
		TLSRequired:                     ftpserver.MandatoryEncryption,
		DisableSite:                     true,
		DefaultTransferType:             ftpserver.TransferTypeBinary,
		DisableASCIIConversion:          true,
		TLSSessionReuse:                 ftpserver.TLSSessionReuseUnchecked,
		ActiveConnectionsCheck:          ftpserver.IPMatchDisabled,
		PasvConnectionsCheck:            ftpserver.IPMatchDisabled,
		PassiveTransferPortMultiplexing: false,
	}
	if d.cfg.PlainFTP {
		// One listener on FTPPort serves both plain FTP and explicit FTPS
		// (AUTH TLS optional for login). Starting a second listener on the
		// same port would always fail to bind.
		settings.TLSRequired = ftpserver.ClearOrEncrypted
		settings.Banner = "Phone Server File Transfer ready (AUTH TLS optional)"
	}
	return settings, nil
}

func (d *driver) ClientConnected(cc ftpserver.ClientContext) (string, error) {
	d.audit.log("ftps", "client.connected", "", cc.RemoteAddr().String(), "ok", "", "")
	return "220 Phone Server File Transfer ready (explicit FTPS required)\r\n", nil
}

func (d *driver) ClientDisconnected(cc ftpserver.ClientContext) {
	d.audit.log("ftps", "client.disconnected", "", cc.RemoteAddr().String(), "ok", "", "")
}

func (d *driver) AuthUser(cc ftpserver.ClientContext, user, pass string) (ftpserver.ClientDriver, error) {
	ok, readOnly, err := d.store.Verify(user, pass)
	if err != nil || !ok {
		d.audit.log("ftps", "auth", user, "login", "", "denied", "")
		return nil, errAuthFailed
	}
	cc.SetPath("/")
	rootFS := d.set.newFS(readOnly || d.cfg.ReadOnly, int64(d.cfg.MaxFileSizeMB)*1024*1024, d.audit, "ftps", user)
	cc.SetExtra(rootFS)
	d.audit.log("ftps", "auth", user, "login", "", "ok", "")
	return rootFS, nil
}

func (d *driver) GetTLSConfig() (*tls.Config, error) {
	return d.tls, nil
}

type rangeGetter struct{ min, max int }

func (r *rangeGetter) FetchNext() (exposed, listened int, ok bool) {
	if r.min > r.max {
		return 0, 0, false
	}
	return r.min, r.min, true
}

func (r *rangeGetter) NumberAttempts() int { return 200 }

// webdavHandler wraps a shared rootSet as WebDAV with Basic auth. Each request
// gets a shallow copy of the inner handler (sharing the LockSystem) with a
// per-user FileSystem, so concurrent requests never race on the shared handler.
type webdavHandler struct {
	inner    *webdav.Handler
	store    *userStore
	readOnly bool
	cfg      *Config
	audit    *Auditor
	set      *rootSet
}

func newWebDAVHandler(cfg *Config, store *userStore, audit *Auditor) (*webdavHandler, error) {
	set, err := openRootSet(cfg.Roots)
	if err != nil {
		return nil, err
	}
	base := set.newFS(cfg.ReadOnly, int64(cfg.MaxFileSizeMB)*1024*1024, audit, "webdav", "")
	h := &webdav.Handler{
		FileSystem: webdavFS{inner: base},
		LockSystem: webdav.NewMemLS(),
		Logger:     func(r *http.Request, err error) { slog.Error("webdav", slog.String("err", err.Error())) },
		Prefix:     "/",
	}
	return &webdavHandler{inner: h, store: store, readOnly: cfg.ReadOnly, cfg: cfg, audit: audit, set: set}, nil
}

func (h *webdavHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	user, pass, ok := r.BasicAuth()
	if !ok {
		w.Header().Set("WWW-Authenticate", `Basic realm="Phone Server File Transfer"`)
		http.Error(w, "401 Unauthorized", http.StatusUnauthorized)
		h.audit.log("webdav", "auth", "", "login", "", "denied", "missing-basic-auth")
		return
	}
	okCred, readOnly, err := h.store.Verify(user, pass)
	if err != nil || !okCred {
		w.Header().Set("WWW-Authenticate", `Basic realm="Phone Server File Transfer"`)
		http.Error(w, "401 Unauthorized", http.StatusUnauthorized)
		h.audit.log("webdav", "auth", user, "login", "", "denied", "")
		return
	}
	effectiveReadOnly := readOnly || h.readOnly
	// Read-only blocks every write method with 403 before touching the FS.
	if effectiveReadOnly && isWebDAVWriteMethod(r.Method) {
		http.Error(w, "403 Forbidden", http.StatusForbidden)
		h.audit.log("webdav", "request", user, r.Method, r.URL.Path, "denied-readonly", "")
		return
	}
	h.audit.log("webdav", "auth", user, "login", "", "ok", "")
	clone := *h.inner
	clone.FileSystem = webdavFS{inner: h.set.newFS(effectiveReadOnly, int64(h.cfg.MaxFileSizeMB)*1024*1024, h.audit, "webdav", user)}
	clone.ServeHTTP(w, r)
	h.audit.log("webdav", "request", user, r.Method, r.URL.Path, "", "")
}

func isWebDAVWriteMethod(m string) bool {
	switch m {
	case http.MethodPut, http.MethodPost, "MKCOL", http.MethodDelete, "MOVE", "COPY", "PROPPATCH", "LOCK", "UNLOCK":
		return true
	}
	return false
}
