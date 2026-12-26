use crate::{
    app::{self, lock, App},
    camera::Options,
    config::Config,
    http::{self, invalid},
};
use serde_json::{json, Value};
use std::{
    io::{self, BufReader, Read, Write},
    net::{TcpListener, TcpStream},
    sync::{
        atomic::{AtomicUsize, Ordering},
        Arc,
    },
    time::Duration,
};
const ORIGIN: &str = "http://127.0.0.1:8891";
fn reply(s: &mut TcpStream, status: u16, kind: &str, body: &[u8]) -> io::Result<()> {
    write!(s,"HTTP/1.1 {status} {}\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; script-src 'nonce-{{NONCE}}'; style-src 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; form-action 'self'\r\n\r\n",if status==200{"OK"}else{"Error"},body.len())?;
    s.write_all(body)
}
fn json_reply(s: &mut TcpStream, status: u16, v: &Value) -> io::Result<()> {
    reply(s, status, "application/json", v.to_string().as_bytes())
}
pub fn bind() -> io::Result<TcpListener> {
    TcpListener::bind("127.0.0.1:8891").map_err(|e| {
        invalid(format!(
            "Cannot bind 127.0.0.1:8891 (is Phone Server Desktop already running?): {e}"
        ))
    })
}
pub fn serve(listener: TcpListener, app: Arc<App>) -> io::Result<()> {
    let count = Arc::new(AtomicUsize::new(0));
    for s in listener.incoming() {
        let mut s = s?;
        s.set_read_timeout(Some(Duration::from_secs(5)))?;
        s.set_write_timeout(Some(Duration::from_secs(3)))?;
        if count.fetch_add(1, Ordering::SeqCst) >= 24 {
            count.fetch_sub(1, Ordering::SeqCst);
            let _ = reply(&mut s, 503, "text/plain", b"Too many clients");
            continue;
        }
        let a = app.clone();
        let c = count.clone();
        std::thread::spawn(move || {
            let _ = handle(&mut s, &a);
            c.fetch_sub(1, Ordering::SeqCst);
        });
    }
    Ok(())
}
fn handle(s: &mut TcpStream, app: &Arc<App>) -> io::Result<()> {
    let mut r = BufReader::new(s.try_clone()?);
    let request = http::line(&mut r, 4096)?.ok_or_else(|| invalid("empty request"))?;
    let p: Vec<_> = request.split_whitespace().collect();
    if p.len() != 3 || p[2] != "HTTP/1.1" {
        return reply(s, 400, "text/plain", b"Bad request");
    }
    let (method, path) = (p[0], p[1]);
    let h = http::headers(&mut r)?;
    if h.get("host").map(String::as_str) != Some("127.0.0.1:8891")
        || h.get("origin").is_some_and(|o| o != ORIGIN)
        || h.get("sec-fetch-site").is_some_and(|s| s == "cross-site")
    {
        return reply(s, 403, "text/plain", b"Local origin only");
    }
    if method == "GET" {
        if let Some((route, query)) = path.split_once('?') {
            if route == "/api/files" {
                let root = app::query_param(query, "root");
                let file_path = app::query_param(query, "path");
                return json_reply(s, 200, &app.files(root.as_deref(), file_path.as_deref()));
            }
            if route == "/api/file" {
                return file_reply(s, app, query);
            }
        }
        return match path{
        "/"=>{let page=include_str!("ui.html").replace("__TOKEN__",&app.token);let nonce=&app.token;write!(s,"HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; script-src 'nonce-{nonce}'; style-src 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; form-action 'self'\r\n\r\n{page}",page.len())},
        "/api/status"=>json_reply(s,200,&app.status()),"/api/cluster"=>json_reply(s,200,&app.cluster()),"/stream"=>stream(s,app),"/favicon.ico"=>reply(s,200,"image/svg+xml",br##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" role="img" aria-label="Phone Server">
  <title>Phone Server</title>
  <defs>
    <linearGradient id="tile" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#101c30"/>
      <stop offset="1" stop-color="#070c16"/>
    </linearGradient>
    <linearGradient id="accent" x1="0" y1="0.1" x2="0" y2="0.95">
      <stop offset="0" stop-color="#8bf0a8"/>
      <stop offset="1" stop-color="#34d399"/>
    </linearGradient>
  </defs>
  <rect width="256" height="256" rx="56" fill="url(#tile)"/>
  <!-- The phone that broadcasts a service. -->
  <rect x="60" y="10" width="136" height="236" rx="32" fill="#16223a"/>
  <rect x="60" y="10" width="136" height="236" rx="32" fill="none" stroke="url(#accent)" stroke-width="7"/>
  <rect x="72" y="32" width="112" height="192" rx="16" fill="#08111f"/>
  <rect x="116" y="19" width="24" height="5" rx="2.5" fill="#3a4a63"/>
  <circle cx="128" cy="140" r="11" fill="url(#accent)"/>
  <path d="M101.04 126.85 A30 30 0 0 1 154.96 126.85" fill="none" stroke="url(#accent)" stroke-width="10" stroke-linecap="round"/>
  <path d="M84.86 118.96 A48 48 0 0 1 171.14 118.96" fill="none" stroke="url(#accent)" stroke-width="10" stroke-linecap="round"/>
  <path d="M72.27 112.82 A62 62 0 0 1 183.73 112.82" fill="none" stroke="url(#accent)" stroke-width="10" stroke-linecap="round"/>
  <rect x="94" y="178" width="68" height="32" rx="9" fill="url(#accent)"/>
  <circle cx="110" cy="194" r="5" fill="#08111f"/>
  <circle cx="126" cy="194" r="5" fill="#08111f"/>
  <rect x="140" y="191" width="14" height="6" rx="3" fill="#08111f"/>
</svg>"##),_=>reply(s,404,"text/plain",b"Not found")};
    }
    if method != "POST" {
        return reply(s, 405, "text/plain", b"Method not allowed");
    }
    if h.get("origin").map(String::as_str) != Some(ORIGIN)
        || h.get("x-phoneserver-token") != Some(&app.token)
    {
        return reply(
            s,
            403,
            "text/plain",
            b"Invalid local control token or Origin",
        );
    }
    if h.contains_key("transfer-encoding")
        || h.get("content-type").map(String::as_str) != Some("application/json")
    {
        return reply(s, 400, "text/plain", b"Expected JSON with Content-Length");
    }
    let n = h
        .get("content-length")
        .and_then(|s| s.parse::<usize>().ok())
        .filter(|&n| n <= 65536)
        .ok_or_else(|| invalid("invalid request length"))?;
    let mut b = vec![0; n];
    r.read_exact(&mut b)?;
    let value: Value = match serde_json::from_slice(&b) {
        Ok(v) => v,
        Err(_) => return reply(s, 400, "text/plain", b"Invalid JSON"),
    };
    let _guard = lock(&app.mutation);
    let result = (|| -> io::Result<()> {
        match path {
            "/api/pair" => {
                let address = value["address"]
                    .as_str()
                    .ok_or_else(|| invalid("address required"))?;
                let code = value["code"]
                    .as_str()
                    .ok_or_else(|| invalid("code required"))?;
                app.update_config(app::pair(address, code)?)
            }
            "/api/unpair" => {
                app.stop_camera()?;
                app.update_config(Config::default())
            }
            "/api/settings" => {
                let mut c = lock(&app.config).clone();
                c.allow_commands = value["allowCommands"]
                    .as_bool()
                    .ok_or_else(|| invalid("allowCommands must be boolean"))?;
                app.update_config(c)
            }
            "/api/control" => app.control_camera(&value),
            "/api/preset" => {
                let name = value["name"]
                    .as_str()
                    .ok_or_else(|| invalid("preset name required"))?;
                let mut c = lock(&app.config).clone();
                if value["delete"] == true {
                    c.camera_presets.remove(name);
                } else {
                    c.camera_presets
                        .insert(name.to_owned(), value["settings"].clone());
                }
                app.update_config(c)
            }
            "/api/webcam" => {
                let options: Options = serde_json::from_value(value["options"].clone())
                    .map_err(|e| invalid(e.to_string()))?;
                app.set_camera(
                    value["enabled"]
                        .as_bool()
                        .ok_or_else(|| invalid("enabled must be boolean"))?,
                    options,
                )
            }
            _ => Err(invalid("unknown endpoint")),
        }
    })();
    match result {
        Ok(()) => json_reply(s, 200, &json!({"ok":true})),
        Err(e) => json_reply(s, 400, &json!({"error":e.to_string()})),
    }
}
fn file_reply(s: &mut TcpStream, app: &Arc<App>, query: &str) -> io::Result<()> {
    let root = app::query_param(query, "root").unwrap_or_default();
    let path = app::query_param(query, "path").unwrap_or_default();
    if root.is_empty() || path.is_empty() {
        return json_reply(s, 400, &json!({"error": "root and path required"}));
    }
    let mut r = match app.file_download(&root, &path) {
        Ok(r) => r,
        Err(e) => return json_reply(s, 404, &json!({"error": e.to_string()})),
    };
    let kind = r
        .headers
        .get("content-type")
        .cloned()
        .unwrap_or_else(|| "application/octet-stream".into());
    let disposition = r
        .headers
        .get("content-disposition")
        .cloned()
        .unwrap_or_else(|| "attachment".into());
    write!(
        s,
        "HTTP/1.1 200 OK\r\nContent-Type: {kind}\r\nContent-Disposition: {disposition}\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n\r\n"
    )?;
    std::io::copy(&mut r.body, s)?;
    s.flush()
}
fn stream(s: &mut TcpStream, app: &App) -> io::Result<()> {
    if !app.camera_on.load(Ordering::SeqCst) {
        return reply(
            s,
            503,
            "text/plain",
            b"Enable the webcam in Phone Server Desktop first",
        );
    }
    write!(s,"HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=hdframe\r\nCache-Control: no-store\r\nConnection: close\r\nX-Content-Type-Options: nosniff\r\nCross-Origin-Resource-Policy: same-origin\r\n\r\n")?;
    let mut seen = 0;
    loop {
        let frame = lock(&app.latest);
        let frame = app
            .changed
            .wait_timeout_while(frame, Duration::from_secs(2), |f| f.sequence == seen)
            .unwrap_or_else(|e| e.into_inner())
            .0;
        if !app.camera_on.load(Ordering::SeqCst) {
            return Ok(());
        }
        if frame.sequence == seen {
            continue;
        }
        seen = frame.sequence;
        let jpeg = frame.jpeg.clone();
        let capture = frame.capture_ms;
        drop(frame);
        if jpeg.is_empty() {
            continue;
        }
        write!(
            s,
            "--hdframe\r\nContent-Type: image/jpeg\r\nContent-Length: {}\r\nX-Frame: {seen}\r\n",
            jpeg.len()
        )?;
        if let Some(t) = capture {
            write!(s, "X-Time: {t}\r\n")?;
        }
        s.write_all(b"\r\n")?;
        s.write_all(&jpeg)?;
        s.write_all(b"\r\n")?;
    }
}
