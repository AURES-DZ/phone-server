package main

import (
	"context"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"github.com/spf13/afero"
	"golang.org/x/net/webdav"
)

// rootFS implements both afero.Fs (FTP) and webdav.FileSystem (WebDAV) over
// os.Root handles. Every path is resolved inside one of the configured roots;
// symlinks escaping a root are refused by os.Root itself.
type rootFS struct {
	roots    map[string]*os.Root
	order    []string
	readOnly bool
	maxBytes int64
	audit    *Auditor
	protocol string
	user     string
	owned    bool
}

// rootSet is the shared set of os.Root handles opened once per daemon. Per-login
// and per-request rootFS values reference it without closing it (the FTP library
// has no close hook for a ClientDriver), so sessions cannot leak file descriptors.
type rootSet struct {
	roots map[string]*os.Root
	order []string
}

func (rs *rootSet) Close() {
	for _, r := range rs.roots {
		_ = r.Close()
	}
}

func (rs *rootSet) newFS(readOnly bool, maxBytes int64, audit *Auditor, protocol, user string) *rootFS {
	return &rootFS{roots: rs.roots, order: rs.order, readOnly: readOnly, maxBytes: maxBytes, audit: audit, protocol: protocol, user: user}
}

func openRootSet(rootDirs []string) (*rootSet, error) {
	if len(rootDirs) == 0 {
		return nil, fmt.Errorf("no roots configured")
	}
	rs := &rootSet{roots: make(map[string]*os.Root)}
	for i, dir := range rootDirs {
		if err := os.MkdirAll(dir, 0700); err != nil {
			rs.Close()
			return nil, err
		}
		r, err := os.OpenRoot(dir)
		if err != nil {
			rs.Close()
			return nil, err
		}
		name := filepath.Base(dir)
		if len(rootDirs) == 1 {
			name = ""
		} else if _, exists := rs.roots[name]; exists {
			name = fmt.Sprintf("%s-%d", name, i)
		}
		rs.roots[name] = r
		rs.order = append(rs.order, name)
	}
	return rs, nil
}

func newRootFS(rootDirs []string, readOnly bool, maxBytes int64, audit *Auditor, protocol, user string) (*rootFS, error) {
	rs, err := openRootSet(rootDirs)
	if err != nil {
		return nil, err
	}
	f := rs.newFS(readOnly, maxBytes, audit, protocol, user)
	f.owned = true
	return f, nil
}

func (f *rootFS) Close() {
	if !f.owned {
		return
	}
	for _, r := range f.roots {
		_ = r.Close()
	}
}

func (f *rootFS) Name() string { return "FileTransferRoot" }

func (f *rootFS) ev(action, name, status string) {
	if f.audit != nil {
		f.audit.log(f.protocol, "file."+action, f.user, action, name, status, "")
	}
}

// resolve maps a virtual client path onto an os.Root and a root-relative path.
// Returns virtual=true for the synthetic top-level directory of multiple roots.
func (f *rootFS) resolve(name string) (*os.Root, string, bool, error) {
	if strings.ContainsRune(name, 0) || strings.ContainsRune(name, '\\') {
		return nil, "", false, fs.ErrInvalid
	}
	name = strings.TrimPrefix(name, "/")
	name = path.Clean("/" + name)
	name = strings.TrimPrefix(name, "/")
	if name == "" {
		name = "."
	}
	parts := strings.Split(name, "/")
	for _, p := range parts {
		if p == ".." {
			return nil, "", false, fs.ErrInvalid
		}
	}
	if len(f.order) == 1 {
		return f.roots[f.order[0]], name, false, nil
	}
	if name == "." {
		return nil, "", true, nil
	}
	rootName := parts[0]
	r, ok := f.roots[rootName]
	if !ok {
		return nil, "", false, fs.ErrNotExist
	}
	inner := strings.Join(parts[1:], "/")
	if inner == "" {
		inner = "."
	}
	return r, inner, false, nil
}

func (f *rootFS) writable(action, name string) error {
	if f.readOnly {
		f.ev(action, name, "denied-readonly")
		return fs.ErrPermission
	}
	return nil
}

func (f *rootFS) Create(name string) (afero.File, error) {
	return f.OpenFile(name, os.O_CREATE|os.O_TRUNC|os.O_RDWR, 0644)
}

func (f *rootFS) Open(name string) (afero.File, error) {
	return f.OpenFile(name, os.O_RDONLY, 0)
}

func (f *rootFS) OpenFile(name string, flag int, perm os.FileMode) (afero.File, error) {
	write := flag&(os.O_WRONLY|os.O_RDWR|os.O_CREATE|os.O_TRUNC|os.O_APPEND) != 0
	if write {
		if err := f.writable("open_write", name); err != nil {
			return nil, err
		}
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil {
		f.ev("open", name, "denied-path")
		return nil, err
	}
	if virtual {
		return newVirtualDir(f.rootInfos()), nil
	}
	file, err := r.OpenFile(inner, flag, perm)
	if err != nil {
		f.ev("open", name, "error")
		return nil, err
	}
	if write && f.maxBytes > 0 {
		return &limitedFile{File: file, remaining: f.maxBytes}, nil
	}
	f.ev("open", name, "ok")
	return file, nil
}

func (f *rootFS) Mkdir(name string, perm os.FileMode) error {
	if err := f.writable("mkdir", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	err = r.Mkdir(inner, perm)
	f.ev("mkdir", name, statusOf(err))
	return err
}

func (f *rootFS) MkdirAll(name string, perm os.FileMode) error {
	if err := f.writable("mkdir", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	err = r.MkdirAll(inner, perm)
	f.ev("mkdir", name, statusOf(err))
	return err
}

func (f *rootFS) Remove(name string) error {
	if err := f.writable("remove", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	err = r.Remove(inner)
	f.ev("remove", name, statusOf(err))
	return err
}

func (f *rootFS) RemoveAll(name string) error {
	if err := f.writable("remove", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	err = r.RemoveAll(inner)
	f.ev("remove", name, statusOf(err))
	return err
}

func (f *rootFS) Rename(oldName, newName string) error {
	if err := f.writable("rename", oldName); err != nil {
		return err
	}
	ro, oldInner, vo, err := f.resolve(oldName)
	rn, newInner, vn, err2 := f.resolve(newName)
	if err != nil || err2 != nil || vo || vn || ro != rn {
		f.ev("rename", oldName, "denied-path")
		return fs.ErrInvalid
	}
	err = ro.Rename(oldInner, newInner)
	f.ev("rename", oldName, statusOf(err))
	return err
}

func (f *rootFS) Stat(name string) (os.FileInfo, error) {
	r, inner, virtual, err := f.resolve(name)
	if err != nil {
		return nil, err
	}
	if virtual {
		return virtualDirInfo{}, nil
	}
	return r.Stat(inner)
}

func (f *rootFS) Lstat(name string) (os.FileInfo, error) {
	r, inner, virtual, err := f.resolve(name)
	if err != nil {
		return nil, err
	}
	if virtual {
		return virtualDirInfo{}, nil
	}
	return r.Lstat(inner)
}

func (f *rootFS) Chmod(name string, mode os.FileMode) error {
	if err := f.writable("chmod", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	return r.Chmod(inner, mode)
}

func (f *rootFS) Chtimes(name string, atime, mtime time.Time) error {
	if err := f.writable("chtimes", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	return r.Chtimes(inner, atime, mtime)
}
func (f *rootFS) Chown(name string, uid, gid int) error {
	if err := f.writable("chown", name); err != nil {
		return err
	}
	r, inner, virtual, err := f.resolve(name)
	if err != nil || virtual {
		return fs.ErrInvalid
	}
	return r.Chown(inner, uid, gid)
}

func (f *rootFS) rootInfos() []os.FileInfo {
	infos := make([]os.FileInfo, 0, len(f.order))
	for _, name := range f.order {
		infos = append(infos, virtualDirInfo{name: name})
	}
	sort.Slice(infos, func(i, j int) bool { return infos[i].Name() < infos[j].Name() })
	return infos
}

// webdavFS adapts rootFS to webdav.FileSystem (whose methods take a context).
type webdavFS struct{ inner *rootFS }

func (w webdavFS) Mkdir(_ context.Context, name string, perm os.FileMode) error {
	return w.inner.Mkdir(name, perm)
}
func (w webdavFS) OpenFile(_ context.Context, name string, flag int, perm os.FileMode) (webdav.File, error) {
	return w.inner.OpenFile(name, flag, perm)
}
func (w webdavFS) RemoveAll(_ context.Context, name string) error { return w.inner.RemoveAll(name) }
func (w webdavFS) Rename(_ context.Context, oldName, newName string) error {
	return w.inner.Rename(oldName, newName)
}
func (w webdavFS) Stat(_ context.Context, name string) (os.FileInfo, error) {
	return w.inner.Stat(name)
}

func statusOf(err error) string {
	if err == nil {
		return "ok"
	}
	if errors.Is(err, fs.ErrPermission) {
		return "denied"
	}
	return "error"
}

type limitedFile struct {
	*os.File
	remaining int64
}

func (l *limitedFile) Write(p []byte) (int, error) {
	if int64(len(p)) > l.remaining {
		n, err := l.File.Write(p[:l.remaining])
		l.remaining -= int64(n)
		if err != nil {
			return n, err
		}
		return n, fmt.Errorf("file exceeds maximum allowed size")
	}
	n, err := l.File.Write(p)
	l.remaining -= int64(n)
	return n, err
}

type virtualDirInfo struct{ name string }

func (v virtualDirInfo) Name() string {
	if v.name == "" {
		return "/"
	}
	return v.name
}
func (v virtualDirInfo) Size() int64        { return 0 }
func (v virtualDirInfo) Mode() os.FileMode  { return os.ModeDir | 0500 }
func (v virtualDirInfo) ModTime() time.Time { return time.Time{} }
func (v virtualDirInfo) IsDir() bool        { return true }
func (v virtualDirInfo) Sys() any           { return nil }

// virtualDir implements afero.File and http.File for the synthetic root listing.
type virtualDir struct {
	infos []os.FileInfo
	pos   int
}

func newVirtualDir(infos []os.FileInfo) *virtualDir   { return &virtualDir{infos: infos} }
func (v *virtualDir) Close() error                    { return nil }
func (v *virtualDir) Name() string                    { return "/" }
func (v *virtualDir) Stat() (os.FileInfo, error)      { return virtualDirInfo{}, nil }
func (v *virtualDir) Sync() error                     { return nil }
func (v *virtualDir) Truncate(int64) error            { return fs.ErrPermission }
func (v *virtualDir) WriteString(string) (int, error) { return 0, fs.ErrPermission }
func (v *virtualDir) Readdir(count int) ([]os.FileInfo, error) {
	if count <= 0 {
		out := append([]os.FileInfo(nil), v.infos[v.pos:]...)
		v.pos = len(v.infos)
		return out, nil
	}
	if v.pos >= len(v.infos) {
		return nil, io.EOF
	}
	end := v.pos + count
	if end > len(v.infos) {
		end = len(v.infos)
	}
	out := append([]os.FileInfo(nil), v.infos[v.pos:end]...)
	v.pos = end
	return out, nil
}
func (v *virtualDir) Readdirnames(n int) ([]string, error) {
	infos, err := v.Readdir(n)
	names := make([]string, 0, len(infos))
	for _, i := range infos {
		names = append(names, i.Name())
	}
	return names, err
}
func (v *virtualDir) Read([]byte) (int, error)           { return 0, io.EOF }
func (v *virtualDir) ReadAt([]byte, int64) (int, error)  { return 0, io.EOF }
func (v *virtualDir) Write([]byte) (int, error)          { return 0, fs.ErrPermission }
func (v *virtualDir) WriteAt([]byte, int64) (int, error) { return 0, fs.ErrPermission }
func (v *virtualDir) Seek(int64, int) (int64, error)     { return 0, fs.ErrInvalid }
