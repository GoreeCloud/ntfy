"""Isolated ntfy API contract fixture. Requires Docker and the pinned upstream image.
Never connects to the production server or uses a real account.
"""
import base64
import json
import re
import secrets
import subprocess
import time
import urllib.error
import urllib.request

IMAGE = "binwiederhier/ntfy@sha256:874299b207a9815e7a0cf551b3a094241db7604fa2d274bbd86f569154b6ea51"


def docker(*args):
    return subprocess.check_output(["docker", *args], stderr=subprocess.PIPE, text=True)


def main():
    name = "gc-notify-qualification-" + secrets.token_hex(8)
    started = False
    try:
        docker("run", "-d", "--rm", "--name", name, "--pull", "never",
               "--publish", "127.0.0.1::80", "--tmpfs", "/fixture:rw,noexec,nosuid,size=16m",
               "-e", "NTFY_AUTH_FILE=/fixture/auth.db",
               "-e", "NTFY_CACHE_FILE=/fixture/cache.db",
               "-e", "NTFY_AUTH_DEFAULT_ACCESS=deny-all", "-e", "NTFY_ENABLE_LOGIN=true", IMAGE, "serve")
        started = True
        port = docker("port", name, "80/tcp").strip().rsplit(":", 1)[1]
        base = "http://127.0.0.1:" + port

        def request(path, token=None, body=None, basic=None, method=None, extra_headers=None):
            headers = {"Accept": "application/x-ndjson", **(extra_headers or {})}
            if token:
                headers["Authorization"] = "Bearer " + token
            if basic is not None:
                headers["Authorization"] = "Basic " + base64.b64encode(("fixture:" + basic).encode()).decode()
            if body is not None:
                headers["Content-Type"] = "application/json"
            payload = None if body is None else json.dumps(body).encode()
            return urllib.request.urlopen(
                urllib.request.Request(base + path, headers=headers, data=payload, method=method), timeout=8)

        for _ in range(40):
            try:
                with request("/v1/health") as response:
                    assert response.status == 200
                break
            except (OSError, AssertionError):
                time.sleep(0.25)
        else:
            raise RuntimeError("fixture health failed")

        password = secrets.token_urlsafe(32)
        docker("exec", "-e", "NTFY_PASSWORD=" + password,
               name, "ntfy", "user", "add", "fixture")
        docker("exec", name, "ntfy", "access", "fixture", "qualification", "rw")
        docker("exec", name, "ntfy", "access", "fixture", "secondary", "rw")
        match = re.search(r"tk_[A-Za-z0-9]+",
                          docker("exec", name, "ntfy", "token", "add", "--expires=5m", "fixture"))
        if not match:
            raise RuntimeError("fixture token format unexpected")
        token = match.group()
        subscription = {"base_url":"https://fixture.example.invalid","topic":"qualification"}
        with request("/v1/account", basic=password) as response:
            assert json.load(response)["username"] == "fixture"
        with request("/v1/account/subscription", body=subscription, basic=password) as response:
            assert response.status == 200
        with request("/v1/account", token) as response:
            assert any(x["base_url"] == subscription["base_url"] and x["topic"] == subscription["topic"] for x in json.load(response).get("subscriptions", []))
        with request("/v1/account/subscription", token, method="DELETE", extra_headers={"X-BaseURL":subscription["base_url"],"X-Topic":subscription["topic"]}) as response:
            assert response.status == 200
        with request("/v1/account", basic=password) as response:
            assert not json.load(response).get("subscriptions")
        print("PASS real ntfy account subscription synchronization across Basic and bearer clients")
        for path, auth in [("/qualification/json?poll=1", None),
                           ("/unauthorized/json?poll=1", token),
                           ("/qualification,unauthorized/json?poll=1", token)]:
            try:
                with request(path, auth):
                    raise AssertionError("unexpected permission")
            except urllib.error.HTTPError as error:
                assert error.code in (401, 403)
        print("PASS anonymous and unauthorized topic denied")
        docker("exec", name, "ntfy", "access", "fixture", "basic-qualification", "rw")
        with request("/", body={"topic": "basic-qualification", "message": "synthetic basic", "tags": ["backup", "family"]}, basic=password) as response:
            assert response.status == 200
            basic_id = json.load(response)["id"]
        with request("/basic-qualification/json?poll=1&since=10m", basic=password) as response:
            assert any((item := json.loads(line)).get("id") == basic_id and item.get("tags") == ["backup", "family"] for line in response if line.strip())
        for path, secret in [("/basic-qualification/json?poll=1", "wrong-password"), ("/unauthorized/json?poll=1", password)]:
            try:
                with request(path, basic=secret):
                    raise AssertionError("unexpected Basic authorization")
            except urllib.error.HTTPError as error:
                assert error.code in (401, 403)
        print("PASS real ntfy Basic authentication, publish, history, wrong password and topic ACL")

        with request("/", token, {"topic": "qualification", "title": "Synthetic",
                                  "message": "first", "priority": 4}) as response:
            first = json.load(response)
            assert response.status == 200 and first["message"] == "first" and first["priority"] == 4
        with request("/qualification/json?poll=1&since=10m", token) as response:
            records = [json.loads(line) for line in response if line.strip()]
            assert any(item.get("id") == first["id"] for item in records)
        print("PASS authenticated publish and history")
        with request("/qualification/json?since=" + first["id"], token) as stream:
            opening = json.loads(stream.readline())
            assert opening["event"] == "open" and opening["topic"] == "qualification"
            with request("/", token, {"topic": "qualification", "message": "second"}) as response:
                second = json.load(response)
            live = json.loads(stream.readline())
            assert live["id"] == second["id"] and live["message"] == "second"
        print("PASS live NDJSON delivery")
        with request("/qualification/json?poll=1&since=" + first["id"], token) as response:
            records = [json.loads(line) for line in response if line.strip()]
            assert [x["id"] for x in records if x.get("event") == "message"] == [second["id"]]
        print("PASS cursor replay")
        # ntfy live streams may replay older cached events even with an ID
        # cursor. Require topic isolation and tolerate only previously seen IDs.
        def next_new_message(stream, topic, known):
            for _ in range(12):
                event = json.loads(stream.readline())
                if event.get("event") != "message":
                    continue
                assert event.get("topic") == topic
                if event.get("id") not in known:
                    return event
            raise AssertionError("No new message within bounded replay")

        # Independent subscriptions: one topic's cursor must not advance another.
        with request("/qualification/json?since=" + second["id"], token) as primary, \
                request("/secondary/json?since=10m", token) as secondary:
            opening = json.loads(primary.readline())
            assert opening["event"] == "open" and opening["topic"] == "qualification"
            opening = json.loads(secondary.readline())
            assert opening["event"] == "open" and opening["topic"] == "secondary"
            with request("/", token, {"topic": "secondary", "message": "third"}) as response:
                third = json.load(response)
            live = next_new_message(secondary, "secondary", set())
            assert live["id"] == third["id"] and live["topic"] == "secondary"
            with request("/", token, {"topic": "qualification", "message": "fourth"}) as response:
                fourth = json.load(response)
            live = next_new_message(primary, "qualification", {first["id"], second["id"]})
            assert live["id"] == fourth["id"] and live["topic"] == "qualification"
        with request("/", token, {"topic": "secondary", "message": "fifth"}) as response:
            fifth = json.load(response)
        for topic, cursor, expected, known in [("qualification", second["id"], fourth["id"], {first["id"], second["id"]}),
                                               ("secondary", third["id"], fifth["id"], {third["id"]})]:
            with request("/" + topic + "/json?poll=1&since=" + cursor, token) as response:
                messages = [json.loads(line) for line in response if line.strip()]
                events = [x for x in messages if x.get("event") == "message"]
                assert all(x.get("topic") == topic for x in events)
                assert [x["id"] for x in events if x["id"] not in known] == [expected]
        print("PASS independent simultaneous topics and isolated replay cursors")
    except subprocess.CalledProcessError:
        # Never print command arguments or output: synthetic secrets may appear.
        raise RuntimeError("fixture container operation failed") from None
    finally:
        if started:
            subprocess.run(["docker", "rm", "-f", name], check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            print("PASS fixture removed")


if __name__ == "__main__":
    main()
