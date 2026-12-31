#!/usr/bin/env python3
"""Run the current source through Docker and an authorized Android test phone."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import posixpath
import re
import shlex
import subprocess
import sys
import tarfile
import time
import uuid
import xml.etree.ElementTree as ET

sys.dont_write_bytecode = True
from device import Blocked, Device, select_device

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
WORKSPACE = REPO.parent
DEFAULT_PACKAGE = "moe.nb4a.beta.debug.go127"


class Report:
    def __init__(self, directory):
        self.directory = directory
        self.results = []
        self.metadata = {"started": datetime.now(timezone.utc).isoformat()}

    def add(self, name, status, detail):
        detail = str(detail)
        self.results.append({"name": name, "status": status, "detail": detail})
        print(f"[{status}] {name}: {detail}", flush=True)
        self.write()

    def check(self, name, function):
        try:
            self.add(name, "PASS", function() or "OK")
            return True
        except Blocked as exc:
            self.add(name, "BLOCKED", exc)
        except Exception as exc:
            self.add(name, "FAIL", f"{type(exc).__name__}: {exc}")
        return False

    def write(self):
        data = {"metadata": self.metadata, "results": self.results}
        (self.directory / "report.json").write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        summary = count_statuses(self.results)
        lines = ["# NekoBox regression report", "", f"PASS {summary['PASS']} | FAIL {summary['FAIL']} | BLOCKED {summary['BLOCKED']} | SKIP {summary['SKIP']}", ""]
        lines.extend(f"- {key}: {value}" for key, value in self.metadata.items())
        lines += ["", "| Test | Status | Detail |", "| --- | --- | --- |"]
        for result in self.results:
            fields = [str(result[key]).replace("|", "\\|").replace("\n", " ") for key in ("name", "status", "detail")]
            lines.append("| " + " | ".join(fields) + " |")
        lines += ["", "## Coverage requiring additional fixtures or manual testing", "",
                  "- All protocol/server combinations, full subscription import/update, and backup/restore data integrity.",
                  "- Live routing decisions, DNS leaks, IPv6/UDP, per-app VPN exclusions, and long-duration stability.",
                  "- UI screen checks only verify navigation; they do not verify the underlying configuration operations.",
                  "- The HTTPS probe uses the phone's mixed proxy. VPN ownership and lifecycle are checked separately.",
                  "- Source tests and device tests refer to the same newly built APK only when installation succeeds."]
        (self.directory / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def count_statuses(results):
    return {status: sum(item["status"] == status for item in results) for status in ("PASS", "FAIL", "BLOCKED", "SKIP")}


def git(directory, *args):
    return subprocess.check_output(["git", "-c", f"safe.directory={directory.as_posix()}", "-C", str(directory), *args])


def make_source_archive(args, report):
    sources = [(REPO, "NekoBoxForAndroid-work"), (args.sing_box, "sing-box"), (args.libneko, "libneko")]
    env = (REPO / "buildScript/lib/core/get_source_env.sh").read_text(encoding="utf-8")
    pinned = dict(re.findall(r'export COMMIT_(\w+)="([0-9a-f]+)"', env))
    if git(args.libneko, "rev-parse", "HEAD").decode().strip() != pinned["LIBNEKO"]:
        raise RuntimeError("libneko checkout does not match the project's pinned revision")
    git(args.sing_box, "merge-base", "--is-ancestor", pinned["SING_BOX"], "HEAD")
    if git(args.sing_box, "status", "--porcelain").strip() or git(args.libneko, "status", "--porcelain").strip():
        raise RuntimeError("Commit or stash changes in the dependency checkouts before testing")
    # Check that each project patch is already reflected in the local sing-box checkout.
    history = git(args.sing_box, "log", "-p", "--no-renames", f'{pinned["SING_BOX"]}..HEAD')
    applied = subprocess.check_output(["git", "patch-id", "--stable"], input=history)
    applied_ids = {line.split()[0] for line in applied.splitlines() if line.strip()}
    for patch in sorted((REPO / "buildScript/lib/core/patches").glob("*.patch")):
        # Later patches can change earlier hunks, so validate ancestry/patch IDs instead of reversing hunks.
        patch_id = subprocess.check_output(["git", "patch-id", "--stable"], input=patch.read_bytes()).split()[0]
        if patch_id not in applied_ids:
            raise RuntimeError(f"sing-box checkout is missing the project patch {patch.name}")

    archive_path = report.directory / "source.tar.gz"
    with tarfile.open(archive_path, "w:gz") as archive:
        for directory, name in sources:
            revision = git(directory, "rev-parse", "HEAD").decode().strip()
            dirty = bool(git(directory, "status", "--porcelain").strip())
            report.metadata[name] = revision + (" (working tree changes included)" if dirty else "")
            entries = git(directory, "ls-files", "-z", "--cached", "--others", "--exclude-standard").split(b"\0")
            for entry in sorted(set(entries)):
                if not entry:
                    continue
                relative = Path(entry.decode("utf-8"))
                if "__pycache__" in relative.parts or relative.suffix == ".pyc":
                    continue
                path = directory / relative
                if path.is_file() and path.resolve().is_relative_to(directory):
                    archive.add(path, arcname=f"{name}/{relative.as_posix()}", recursive=False)
    report.metadata["source_sha256"] = hashlib.sha256(archive_path.read_bytes()).hexdigest()
    report.write()
    return archive_path


def read_credentials(path):
    values = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        match = re.match(r"^([A-Za-z]+)\W+(.+)$", line.strip())
        if match:
            values[match.group(1).lower()] = match.group(2).strip()
    return values["host"], values["user"], values["pwd"]


def mkdir_p(sftp, directory):
    try:
        sftp.stat(directory)
    except FileNotFoundError:
        mkdir_p(sftp, posixpath.dirname(directory))
        sftp.mkdir(directory)


def download_directory(sftp, directory, local):
    import stat
    local.mkdir(parents=True, exist_ok=True)
    for item in sftp.listdir_attr(directory):
        target = local / item.filename
        if not target.resolve().is_relative_to(local.resolve()):
            raise RuntimeError("Invalid remote report file path")
        source = posixpath.join(directory, item.filename)
        if stat.S_ISDIR(item.st_mode):
            download_directory(sftp, source, target)
        elif stat.S_ISREG(item.st_mode):
            sftp.get(source, str(target))


def run_remote(client, password, command, log):
    stdin, stdout, stderr = client.exec_command("sudo -S -p '' " + shlex.join(command))
    stdin.write(password + "\n")
    stdin.flush()
    channel = stdout.channel
    channel.shutdown_write()
    with log.open("wb") as destination:
        while True:
            for ready, receive in ((channel.recv_ready, channel.recv), (channel.recv_stderr_ready, channel.recv_stderr)):
                if ready():
                    chunk = receive(65536)
                    destination.write(chunk)
                    destination.flush()
                    for line in chunk.decode("utf-8", "replace").splitlines():
                        if line.startswith("REGRESSION:") or line.startswith("BUILD SUCCESSFUL"):
                            print(line, flush=True)
            if channel.exit_status_ready() and not channel.recv_ready() and not channel.recv_stderr_ready():
                return channel.recv_exit_status()
            time.sleep(0.1)


def test_counts(path):
    counts = {"pass": 0, "fail": 0, "skip": 0}
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        try:
            event = json.loads(line)
        except json.JSONDecodeError:
            continue
        if event.get("Test") and event.get("Action") in counts:
            counts[event["Action"]] += 1
    return f"{counts['pass']} passed, {counts['fail']} failed, {counts['skip']} skipped"


def junit_counts(directory):
    totals = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    for xml in directory.glob("TEST-*.xml"):
        root = ET.parse(xml).getroot()
        for name in totals:
            totals[name] += int(root.get(name, 0))
    passed = totals["tests"] - totals["failures"] - totals["errors"] - totals["skipped"]
    return f"{passed}/{totals['tests']} passed, {totals['failures']} failures, {totals['errors']} errors, {totals['skipped']} skipped"


def build(args, report):
    import paramiko

    archive = make_source_archive(args, report)
    host, user, password = read_credentials(args.ssh_file)
    client = paramiko.SSHClient()
    client.load_system_host_keys()
    client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    client.connect(host, username=user, password=password, timeout=15, banner_timeout=15, auth_timeout=15)
    name = f"nb4a-regression-{report.directory.name}"
    try:
        with client.open_sftp() as sftp:
            remote_root = args.remote_root or posixpath.join(sftp.normalize("."), "nb4a-sing114")
            remote_dir = posixpath.join(remote_root, "regression", report.directory.name)
            output = posixpath.join(remote_dir, "out")
            for path in (output, *(posixpath.join(remote_root, p) for p in
                                  ("gopath127", "go-build-cache127", "gradle-cache", "debug-signing"))):
                mkdir_p(sftp, path)
            sftp.put(str(archive), remote_dir + "/source.tar.gz")
            for local, filename in ((HERE / "container.sh", "container.sh"),
                                    (REPO / "docker/go127/build-in-container.sh", "nb4a-build")):
                with sftp.file(remote_dir + "/" + filename, "wb") as file:
                    file.write(local.read_bytes().replace(b"\r\n", b"\n"))
                sftp.chmod(remote_dir + "/" + filename, 0o755)
            command = ["docker", "run", "--rm", "--name", name, "--network", "host"]
            if args.proxy_port:
                proxy = f"socks5h://127.0.0.1:{args.proxy_port}"
                for key in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY"):
                    command += ["-e", f"{key}={proxy}"]
                command += ["-e", "SOCKS_PROXY_HOST=127.0.0.1", "-e", f"SOCKS_PROXY_PORT={args.proxy_port}"]
            suffix = args.package.removeprefix("moe.nb4a.beta.debug.") if args.package != "moe.nb4a.beta.debug" else ""
            command += ["-e", f"TEST_PACKAGE_SUFFIX={suffix}"]
            mounts = {
                remote_dir + "/source.tar.gz": "/tmp/source.tar.gz:ro",
                remote_dir + "/container.sh": "/usr/local/bin/nb4a-regression:ro",
                remote_dir + "/nb4a-build": "/usr/local/bin/nb4a-build:ro",
                output: "/out",
                remote_root + "/gopath127": "/opt/gopath",
                remote_root + "/go-build-cache127": "/root/.cache/go-build",
                remote_root + "/gradle-cache": "/root/.gradle",
                remote_root + "/debug-signing": "/root/.android",
            }
            for source, destination in mounts.items():
                command += ["-v", f"{source}:{destination}"]
            command += [args.image, "bash", "/usr/local/bin/nb4a-regression"]
            print(f"Running Docker build and unit tests ({args.image})", flush=True)
            try:
                code = run_remote(client, password, command, report.directory / "build.log")
            except KeyboardInterrupt:
                run_remote(client, password, ["docker", "stop", name], report.directory / "stop.log")
                raise
            download_directory(sftp, output, report.directory / "artifacts")
    finally:
        client.close()

    artifacts = report.directory / "artifacts"
    stages_file = artifacts / "stages.tsv"
    if not stages_file.is_file():
        raise RuntimeError(f"Container exited {code} without producing stage results; see build.log")
    stages = dict(line.split("\t") for line in stages_file.read_text().splitlines())
    report.add("AAR and APK build", "PASS" if stages.get("build") == "0" else "FAIL", "See build.log")
    for stage, title in (("libcore", "libcore Go tests"), ("sing-box", "sing-box routing/protocol/statistics tests")):
        log = artifacts / f"{stage}.jsonl"
        detail = test_counts(log) if log.exists() else "No test output"
        report.add(title, "PASS" if stages.get(stage) == "0" else "FAIL", detail)
    android = stages.get("android")
    report.add("Android JVM tests", "PASS" if android == "0" else "BLOCKED" if android == "125" else "FAIL",
               junit_counts(artifacts / "junit"))
    if code or any(value != "0" for value in stages.values()):
        return None
    apk = next(artifacts.glob("*arm64-v8a*.apk"), None)
    badging = (artifacts / "apk-badging.txt").read_text(encoding="utf-8", errors="replace")
    if not apk or f"package: name='{args.package}'" not in badging:
        raise RuntimeError("Built APK package does not match the selected test package")
    report.metadata["apk_sha256"] = hashlib.sha256(apk.read_bytes()).hexdigest()
    report.write()
    return apk


def run_device(args, report, apk):
    serial = select_device(args.adb, args.serial)
    device = Device(args.adb, serial, args.package)
    report.add("Device and debug package", "PASS", device.setup())
    initial = device.state()
    always_on = device.shell("settings", "get", "secure", "always_on_vpn_app")
    if always_on not in ("", "null"):
        raise Blocked("Disable Android's always-on VPN before running start/stop tests")
    report.metadata["initial_service_state"] = initial
    report.metadata["device_apk"] = "newly built APK" if apk else "existing installed APK (device-only run)"
    before = device.crash_markers()
    try:
        if args.uiautomator2:
            try:
                import uiautomator2
            except ImportError as exc:
                raise Blocked("Install the optional uiautomator2 package to use --uiautomator2") from exc
            device.ui_helper = uiautomator2.connect(serial)
            report.metadata["ui_driver"] = "uiautomator2"
        if apk:
            device.set_connected(False)
            if not report.check("Install new test APK", lambda: device.install(apk)):
                raise Blocked("APK update failed; existing app data retained")
        if not report.check("Open configuration screen", device.open_main):
            return
        if args.group_switches:
            if not report.check("Group switches and frame statistics", device.group_switches):
                return
        if not report.check("Start proxy/VPN", lambda: device.set_connected(True)):
            return
        report.check("App URL connection test", device.url_test)
        report.check("HTTPS via phone's proxy", lambda: device.test_https(args.mixed_port, args.probe_url, args.probe_status))
        report.check("Traffic rate display", device.traffic_display)
        report.check("Background service", device.background)
        for index in range(args.cycles):
            if not report.check(f"Cycle {index + 1}: stop", lambda: device.set_connected(False)):
                break
            if not report.check(f"Cycle {index + 1}: start", lambda: device.set_connected(True)):
                break
            report.check(f"Cycle {index + 1}: URL test", device.url_test)
        for title, page in (("Group/subscription screen", "nav_group"), ("Routing screen", "nav_route"),
                            ("Settings screen", "nav_settings"), ("Tools screen", "nav_tools"), ("Log screen", "nav_logcat")):
            displayed = report.check(title, lambda page=page: device.navigate(page))
            if displayed and page == "nav_settings" and args.drawer_back:
                report.check("Compose drawer and back stack", device.drawer_back)
        if args.wifi_reconnect:
            report.check("Wi-Fi reconnect", device.wifi_reconnect)
        else:
            report.add("Wi-Fi reconnect", "SKIP", "Use --wifi-reconnect with USB ADB to test network interruption")
    finally:
        def restore():
            state = device.set_connected(initial != "stopped")
            if state != initial:
                raise RuntimeError(f"Restored state {state} differs from initial {initial}")
            return state
        report.check("Restore original service state", restore)
        def crashes():
            new = device.crash_markers() - before
            if new:
                # Store only target-process markers, never complete device log buffers.
                (report.directory / "crash-markers.txt").write_text("\n".join(new.elements()), encoding="utf-8")
                raise RuntimeError(f"{sum(new.values())} new crash/ANR markers recorded")
            return "No new crash or ANR markers for the target test package"
        report.check("Crash and ANR scan", crashes)
        if device.ui_helper is not None:
            device.ui_helper.stop_uiautomator()


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--device-only", action="store_true", help="Test the installed package without building/installing")
    mode.add_argument("--build-only", action="store_true", help="Run Docker build and unit tests without touching a phone")
    parser.add_argument("--ssh-file", type=Path, default=WORKSPACE / "ssh.txt")
    parser.add_argument("--remote-root", help="Existing Docker cache directory on the compile host")
    parser.add_argument("--sing-box", type=Path, default=WORKSPACE / "sing-box-1.15")
    parser.add_argument("--libneko", type=Path, default=WORKSPACE / "libneko")
    parser.add_argument("--image", default="nb4a-go127:1.27.5")
    parser.add_argument("--proxy-port", type=int, default=1080, help="Compile host SOCKS5 port; zero disables proxy")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--uiautomator2", action="store_true",
                        help="Use the optional UIAutomator2 device helper for hierarchy dumps")
    parser.add_argument("--package", default=DEFAULT_PACKAGE)
    parser.add_argument("--mixed-port", type=int, default=2080, help="Device's configured mixed proxy port")
    parser.add_argument("--probe-url", default="https://www.gstatic.com/generate_204")
    parser.add_argument("--probe-status", type=int, default=204)
    parser.add_argument("--cycles", type=int, default=2)
    parser.add_argument("--drawer-back", action="store_true", help="Check Compose drawer dismissal and return to profiles")
    parser.add_argument("--group-switches", action="store_true", help="Measure six Compose tab switches and restore the original tab")
    parser.add_argument("--wifi-reconnect", action="store_true", help="Also temporarily disable and re-enable Wi-Fi")
    args = parser.parse_args()
    if not re.fullmatch(r"moe\.nb4a\.beta\.debug(?:\.[a-zA-Z0-9_]+)*", args.package):
        parser.error("Only NekoBox debug package names are accepted")
    if args.cycles < 1 or not 1 <= args.mixed_port <= 65535 or not 0 <= args.proxy_port <= 65535:
        parser.error("Invalid cycle count or port")
    args.sing_box = args.sing_box.resolve()
    args.libneko = args.libneko.resolve()
    return args


def main():
    args = parse_args()
    run_id = datetime.now().strftime("%Y%m%d-%H%M%S") + "-" + uuid.uuid4().hex[:8]
    directory = REPO / "build" / "regression" / run_id
    directory.mkdir(parents=True)
    report = Report(directory)
    try:
        apk = None
        if not args.device_only:
            try:
                apk = build(args, report)
            except Exception as exc:
                report.add("Docker regression", "FAIL", f"{type(exc).__name__}: {exc}")
        if not args.build_only:
            if args.device_only or apk:
                try:
                    run_device(args, report, apk)
                except Blocked as exc:
                    report.add("Device regression", "BLOCKED", exc)
                except Exception as exc:
                    report.add("Device regression", "FAIL", f"{type(exc).__name__}: {exc}")
            else:
                report.add("Device regression", "BLOCKED", "Current source did not produce a passing build and test APK")
    except KeyboardInterrupt:
        report.add("Regression interrupted", "BLOCKED", "Interrupted by user")
    finally:
        report.metadata["finished"] = datetime.now(timezone.utc).isoformat()
        report.write()
        print(f"Report: {directory / 'report.md'}", flush=True)
    summary = count_statuses(report.results)
    return 1 if summary["FAIL"] else 2 if summary["BLOCKED"] else 0


if __name__ == "__main__":
    sys.exit(main())
