"""Synthetic loopback HTTPS qualification of the real Linux NotifyClient.
No production servers, credentials, or OS trust-store modifications.
"""
import base64
import collections
import http.server
import json
import pathlib
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse

TOKEN = "Bearer synthetic-fixture-token"


def run_fixture(run_client, background=False, basic=False):
    expected_auth = "Basic " + base64.b64encode(b"fixture:synthetic password").decode() if basic else TOKEN
    with tempfile.TemporaryDirectory(prefix="notify-native-tls-") as directory:
        root = pathlib.Path(directory)
        cert, key = root / "fixture.pem", root / "fixture.key"
        subprocess.run([
            "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
            "-days", "1", "-subj", "/CN=Notify isolated fixture",
            "-addext", "subjectAltName=IP:127.0.0.1",
            "-addext", "basicConstraints=critical,CA:TRUE",
            "-keyout", str(key), "-out", str(cert),
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        state = collections.Counter()
        failures = []
        lock = threading.Lock()
        finish = threading.Event()
        stamp = int(time.time())
        account_names = set(("alpha","beta","gamma","delta","epsilon","zeta","redirect","denied","extra1","extra2","extra3","extra4","extra5","extra6","extra7"))

        def frame(topic, mid, event="message", body=""):
            return json.dumps({"event": event, "topic": topic, "id": mid,
                               "time": stamp, "title": "Synthetic",
                               "message": body, "priority": 3, "tags": ["fixture", "backup"]}).encode() + b"\n"

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *_):
                pass

            def check_token(self):
                if self.headers.get("Authorization") == expected_auth:
                    return True
                with lock:
                    failures.append("missing or incorrect synthetic auth")
                self.send_error(401)
                return False

            def json_reply(self, value):
                payload = json.dumps(value).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)
                self.wfile.flush()

            def do_GET(self):
                path = urllib.parse.urlsplit(self.path)
                with lock:
                    state["requests"] += 1
                    state[path.path] += 1
                if path.path == "/sink":
                    with lock:
                        failures.append("redirect was followed")
                    self.send_error(403)
                    return
                if not self.check_token():
                    return
                if path.path == "/v1/account":
                    base = "https://127.0.0.1:" + str(self.server.server_port)
                    with lock:
                        subscriptions = [{"base_url":base,"topic":name} for name in sorted(account_names)]
                    subscriptions.append({"base_url":"https://other.example.invalid","topic":"foreign"})
                    self.json_reply({"username":"fixture","subscriptions":subscriptions})
                    return
                if path.path == "/redirect/json":
                    self.send_response(302)
                    self.send_header("Location", "/sink")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                if path.path == "/denied/json":
                    self.send_error(403)
                    return
                if path.path == "/background/json" and background:
                    self.send_response(200)
                    self.send_header("Content-Type", "application/x-ndjson")
                    self.send_header("Connection", "close")
                    self.end_headers()
                    self.close_connection = True
                    try:
                        self.wfile.write(frame("background", "open", "open"))
                        self.wfile.flush()
                        time.sleep(3)
                        self.wfile.write(frame("background", "bg1", body="synthetic background"))
                        self.wfile.flush()
                        finish.wait(20)
                    except (OSError, ssl.SSLError):
                        pass
                    return
                names = {"/alpha/json": "alpha", "/beta/json": "beta",
                         "/gamma/json": "gamma", "/delta/json": "delta",
                         "/epsilon/json": "epsilon", "/zeta/json": "zeta"}
                names.update({"/"+name+"/json":name for name in ['extra1', 'extra2', 'extra3', 'extra4', 'extra5', 'extra6', 'extra7']})
                topic = names.get(path.path)
                if not topic:
                    self.send_error(404)
                    return
                cursor = urllib.parse.parse_qs(path.query).get("since", [""])[0]
                initial = cursor == "10m"
                prefix = topic[0]
                if not initial and (topic not in ("alpha", "beta") or cursor != prefix + "1"):
                    with lock:
                        failures.append("unexpected replay cursor")
                    self.send_error(400)
                    return
                with lock:
                    state[topic + ("_initial" if initial else "_resume")] += 1
                payload = frame(topic, "open", "open")
                if topic in ("alpha", "beta"):
                    payload += frame("not-subscribed", "bad", body="must not appear")
                    payload += frame(topic, prefix + "1", body="first")
                    if not initial:
                        payload += frame(topic, prefix + "2", body="second")
                # Initial alpha/beta responses close to force independent reconnect.
                # Others stay open; this exercises the per-host connection pool.
                long_lived = topic not in ("alpha", "beta") or not initial
                self.send_response(200)
                self.send_header("Content-Type", "application/x-ndjson")
                self.send_header("Connection", "close")
                if not long_lived:
                    self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.close_connection = True
                try:
                    self.wfile.write(payload)
                    self.wfile.flush()
                    if long_lived:
                        finish.wait(20)
                except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
                    pass

            def do_DELETE(self):
                if not self.check_token(): return
                base = "https://127.0.0.1:" + str(self.server.server_port)
                if self.path != "/v1/account/subscription" or self.headers.get("X-BaseURL") != base or self.headers.get("X-Topic") != "zz-added":
                    self.send_error(400); return
                with lock:
                    account_names.discard("zz-added")
                    state["account_delete"] += 1
                self.json_reply({"success":True})

            def do_POST(self):
                with lock:
                    state["requests"] += 1
                if not self.check_token():
                    return
                size = int(self.headers.get("Content-Length", "0"))
                if self.path == "/v1/account/subscription" and 0 < size <= 8192:
                    value = json.loads(self.rfile.read(size))
                    base = "https://127.0.0.1:" + str(self.server.server_port)
                    if value != {"base_url":base,"topic":"zz-added"}:
                        self.send_error(400); return
                    with lock:
                        account_names.add("zz-added")
                        state["account_add"] += 1
                    self.json_reply(value)
                    return
                with lock:
                    state["publish"] += 1
                if self.path != "/" or not 0 < size <= 8192:
                    self.send_error(400)
                    return
                value = json.loads(self.rfile.read(size))
                if value != {"topic": "beta", "title": "Synthetic",
                             "message": "Native TLS publish", "priority": 4, "tags": ["fixture", "backup"]}:
                    with lock:
                        failures.append("incorrect publish payload")
                    self.send_error(400)
                    return
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")
                self.wfile.flush()

        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)

        class Server(http.server.ThreadingHTTPServer):
            daemon_threads = True

            def handle_error(self, request, client_address):
                with lock:
                    failures.append("fixture request handling failed")

            # Keep TLS negotiation out of the accepting thread. A stalled client
            # must not prevent shutdown or other connections from being accepted.
            def process_request_thread(self, request, client_address):
                try:
                    request.settimeout(5)
                    with context.wrap_socket(request, server_side=True) as secured:
                        secured.settimeout(10)
                        super().process_request_thread(secured, client_address)
                except (OSError, ssl.SSLError):
                    request.close()

        with Server(("127.0.0.1", 0), Handler) as server:
            worker = threading.Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                if background:
                    run_client("background", server.server_port, cert)
                    with lock:
                        assert not failures, failures
                        assert 1 <= state["/background/json"] <= 2
                        assert state["requests"] == state["/background/json"]
                        assert state["publish"] == 0
                    print("PASS isolated Android background lifecycle")
                    return
                for mode in ("untrusted", "wrong-host"):
                    run_client(mode, server.server_port, cert)
                    with lock:
                        assert state["requests"] == 0, "HTTP request reached server after TLS rejection"
                run_client("trusted-basic" if basic else "trusted", server.server_port, cert)
                with lock:
                    assert not failures, failures
                    assert state["alpha_initial"] >= 1 and state["alpha_resume"] >= 1
                    assert state["beta_initial"] >= 1 and state["beta_resume"] >= 1
                    assert all(state[x + "_initial"] >= 1 for x in ("gamma", "delta", "epsilon", "zeta"))
                    assert state["/redirect/json"] == 1 and state["/denied/json"] == 1
                    assert state["publish"] == 1 and state["/sink"] == 0
                    assert state["/v1/account"] >= 1 and state["/foreign/json"] == 0
                    assert all(state[name+"_initial"] >= 1 for name in ['extra1', 'extra2', 'extra3', 'extra4', 'extra5', 'extra6', 'extra7'])
                    assert state["account_add"] == 1 and state["account_delete"] == 1
                    assert "zz-added" not in account_names
                print("PASS native TLS trust, hostname, redirect refusal, topic isolation and publish under concurrent subscriptions")
            finally:
                finish.set()
                server.shutdown()
                worker.join(timeout=5)


def main():
    executable = pathlib.Path(sys.argv[1]).resolve(strict=True)
    for basic in (False, True):
        run_fixture(lambda mode, port, cert: subprocess.run(
            [str(executable), mode, str(port), str(cert)], check=True,
            timeout=22 if mode.startswith("trusted") else 8), basic=basic)


if __name__ == "__main__":
    main()
