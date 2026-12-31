"""ADB checks for an existing NekoBox debug installation."""

from collections import Counter
import http.client
import re
import ssl
import subprocess
import time
from urllib.parse import urlsplit
import uuid
import xml.etree.ElementTree as ET


class Blocked(RuntimeError):
    pass


def adb_output(adb, *args, timeout=30):
    for attempt in range(2):
        result = subprocess.run(
            [adb, *args], capture_output=True, encoding="utf-8", errors="replace", timeout=timeout
        )
        if result.returncode == 0 or result.returncode not in (137,):
            break
        time.sleep(0.5)
    if result.returncode:
        # Do not include UI contents, connection settings or unrelated device logs.
        action = args[2] if args[0] == "-s" and len(args) > 2 else args[0]
        raise RuntimeError(f"ADB {action} failed (exit {result.returncode})")
    return result.stdout.strip()


def select_device(adb, requested):
    output = adb_output(adb, "devices")
    devices = [line.split()[0] for line in output.splitlines()[1:] if len(line.split()) >= 2
               and line.split()[1] == "device"]
    if requested:
        if requested not in devices:
            raise Blocked("Requested ADB device is not authorized or connected")
        return requested
    if len(devices) != 1:
        raise Blocked("Connect exactly one authorized ADB device, or use --serial")
    return devices[0]


class Device:
    def __init__(self, adb, serial, package):
        self.adb = adb
        self.serial = serial
        self.package = package
        self.uid = None
        self.ui_helper = None

    def call(self, *args, timeout=30):
        return adb_output(self.adb, "-s", self.serial, *args, timeout=timeout)

    def shell(self, *args, timeout=30):
        return self.call("shell", *args, timeout=timeout)

    def setup(self):
        packages = self.shell("pm", "list", "packages", "-U", self.package)
        match = re.search(rf"^package:{re.escape(self.package)}\s+uid:(\d+)\s*$", packages, re.M)
        if not match:
            raise Blocked("Install the test package and configure a working node first")
        self.uid = int(match.group(1))
        self.shell("run-as", self.package, "id")
        android = self.shell("getprop", "ro.build.version.release")
        model = self.shell("getprop", "ro.product.model")
        return f"{model}, Android {android}, {self.package}"

    def state(self):
        connections = self.shell("dumpsys", "connectivity")
        for line in connections.splitlines():
            if "NetworkAgentInfo" not in line or not re.search(
                r"type:\s*VPN\b|Transports:[^\]]*\bVPN\b", line
            ) or "DISCONNECTED" in line:
                continue
            owner = re.search(r"(?:EstablishingAppUid|[Oo]wnerUid):\s*(\d+)", line)
            if owner and int(owner.group(1)) == self.uid:
                return "vpn"
            raise Blocked("A different or unidentified VPN is active on this device")
        services = self.shell("dumpsys", "activity", "services", self.package)
        for record in services.split("ServiceRecord{")[1:]:
            if f"{self.package}/io.nekohasekai.sagernet.bg.ProxyService" in record.splitlines()[0]:
                if "isForeground=true" in record or "startRequested=true" in record:
                    return "proxy"
        return "stopped"

    def wait_state(self, connected, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            state = self.state()
            if (state != "stopped") == connected:
                return state
            time.sleep(0.6)
        raise RuntimeError("Timed out waiting for the proxy service to change state")

    def tree(self):
        if self.ui_helper is not None:
            try:
                return ET.fromstring(self.ui_helper.dump_hierarchy())
            except Exception as exc:
                raise RuntimeError("UIAutomator2 hierarchy unavailable") from exc
        path = f"/data/local/tmp/nb4a-regression-{uuid.uuid4().hex}.xml"
        try:
            self.shell("uiautomator", "dump", path, timeout=25)
            content = self.call("exec-out", "cat", path)
            return ET.fromstring(content)
        except (ET.ParseError, subprocess.TimeoutExpired, RuntimeError) as exc:
            raise RuntimeError("UI hierarchy unavailable; unlock the phone and keep the screen on") from exc
        finally:
            try:
                self.shell("rm", "-f", path, timeout=5)
            except Exception:
                pass

    def node(self, tree, resource_id):
        full_id = resource_id if ":id/" in resource_id else f"{self.package}:id/{resource_id}"
        return next((n for n in tree.iter("node") if n.get("resource-id") == full_id), None)

    def wait_ui(self, predicate, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                tree = self.tree()
                if predicate(tree):
                    return tree
            except RuntimeError:
                pass
            time.sleep(0.5)
        raise Blocked("UI automation could not read the expected screen; keep the phone unlocked and try again")

    def tap_node(self, node):
        if node is None or node.get("enabled") == "false":
            raise RuntimeError("Requested UI control is absent or disabled")
        bounds = node.get("bounds", "")
        coordinates = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if not coordinates:
            raise RuntimeError("Invalid test control bounds")
        x1, y1, x2, y2 = map(int, coordinates.groups())
        if x1 >= x2 or y1 >= y2:
            raise RuntimeError("Test control is outside the visible screen")
        self.shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def dismiss_preview(self, tree):
        texts = " ".join(n.get("text", "") for n in tree.iter("node"))
        title = self.node(tree, "alertTitle")
        preview_title = title is not None and title.get("text", "").startswith("pre-")
        if preview_title or "This application is a preview version" in texts or "本应用为预览版" in texts:
            self.tap_node(self.node(tree, "android:id/button1"))
            return True
        return False

    def open_main(self):
        self.shell("am", "start", "-W", "-n",
                   f"{self.package}/io.nekohasekai.sagernet.ui.MainActivity", timeout=30)
        tree = self.wait_ui(lambda t: self.node(t, "toolbar") is not None
                            or self.node(t, "android:id/button1") is not None)
        if self.dismiss_preview(tree):
            tree = self.wait_ui(lambda t: self.node(t, "toolbar") is not None)
        if self.node(tree, "action_misc") is None or self.node(tree, "fab") is None:
            self.navigate("nav_configuration", tree)
        self.wait_ui(lambda t: self.node(t, "fab") is not None)

    def navigate(self, page, tree=None):
        tree = tree if tree is not None else self.wait_ui(lambda t: self.node(t, "toolbar") is not None)
        menu_item = self.node(tree, page)
        if menu_item is None:
            toolbar = self.node(tree, "toolbar")
            if toolbar is None:
                raise RuntimeError("App toolbar is not visible")
            buttons = [n for n in toolbar.iter("node") if n.get("class") == "android.widget.ImageButton"
                       and n.get("clickable") == "true"]
            button = self.node(toolbar, "open_drawer")
            if button is None and buttons:
                button = buttons[0]
            if button is None:
                raise RuntimeError("Navigation drawer button is not visible")
            self.tap_node(button)
            tree = self.wait_ui(lambda t: self.node(t, page) is not None)
            menu_item = self.node(tree, page)
        title = next((n.get("text") for n in menu_item.iter("node") if n.get("text")), "")
        self.tap_node(menu_item)
        if page == "nav_configuration":
            self.wait_ui(lambda t: self.node(t, "action_misc") is not None
                         and self.node(t, "fab") is not None)
        else:
            def has_title(t):
                toolbar = self.node(t, "toolbar")
                return toolbar is not None and bool(title) and any(
                    n.get("text") == title for n in toolbar.iter("node")
                ) and self.node(t, page) is None
            self.wait_ui(has_title)
        return "Screen displayed"

    def drawer_back(self):
        tree = self.wait_ui(lambda t: self.node(t, "open_drawer") is not None)
        self.tap_node(self.node(tree, "open_drawer"))
        self.wait_ui(lambda t: self.node(t, "nav_settings") is not None)
        self.shell("input", "keyevent", "KEYCODE_BACK")
        self.wait_ui(lambda t: self.node(t, "open_drawer") is not None
                     and self.node(t, "nav_settings") is None
                     and self.node(t, "action_misc") is None)
        self.shell("input", "keyevent", "KEYCODE_BACK")
        self.wait_ui(lambda t: self.node(t, "action_misc") is not None
                     and self.node(t, "fab") is not None)
        return "First back closed the drawer, second returned to profiles"

    def set_connected(self, connected):
        state = self.state()
        if (state != "stopped") == connected:
            return state
        self.open_main()
        tree = self.wait_ui(lambda t: self.node(t, "fab") is not None
                            and self.node(t, "fab").get("enabled") == "true")
        self.tap_node(self.node(tree, "fab"))
        if connected:
            # A newly installed debug app may need Android's VPN consent.
            time.sleep(1)
            if self.state() == "stopped":
                try:
                    tree = self.tree()
                except RuntimeError:
                    tree = ET.Element("hierarchy")
                consent = next((n for n in tree.iter("node") if n.get("package") == "com.android.vpndialogs"
                                and n.get("resource-id") == "android:id/button1"), None)
                if consent is not None:
                    self.tap_node(consent)
        state = self.wait_state(connected)
        if connected:
            self.wait_ui(lambda t: self.node(t, "status") is not None and self.node(t, "stats") is not None
                         and self.node(t, "stats").get("enabled") == "true")
        return state

    @staticmethod
    def visible_text(node):
        # Compose buttons expose their label on a child in the accessibility tree.
        return " ".join(part.get("text", "") for part in node.iter("node")).strip()

    def group_switches(self):
        """Exercise only the Compose tabs. Keep private group labels out of reports."""
        def tabs(tree):
            bar = self.node(tree, "group_tab")
            if bar is None:
                return {}
            result = {}
            for node in bar.iter("node"):
                if node.get("selected") != "true" and node.get("clickable") != "true":
                    continue
                label = self.visible_text(node)
                bounds = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
                if not label or len(bounds) != 4 or bounds[2] - bounds[0] < 48:
                    continue
                if label in result:
                    raise Blocked("Visible group names must be unique for the switch test")
                result[label] = node
            return result

        def selected(items):
            return next((key for key, n in items.items() if n.get("selected") == "true"), None)

        def switch(target):
            items = tabs(self.tree())
            if selected(items) == target:
                return
            if target not in items:
                raise Blocked("Requested adjacent tab is no longer visible")
            self.tap_node(items[target])
            time.sleep(1.15)
            self.wait_ui(lambda t: selected(tabs(t)) == target and
                         self.node(t, "configuration_list") is not None, timeout=8)

        time.sleep(2)
        items = tabs(self.tree())
        initial = selected(items)
        if initial is None or len(items) < 2:
            raise Blocked("Two visible Compose group tabs are required")
        index = list(items).index(initial)
        other = list(items)[index + 1 if index + 1 < len(items) else index - 1]
        gaps, counts, normal_gaps = [], [], []

        def max_gap(times):
            ordered = sorted(set(times))
            if len(ordered) < 2:
                raise Blocked("Insufficient frame statistics")
            return round(max(b - a for a, b in zip(ordered, ordered[1:])) / 1e6)

        try:
            for target in [other, initial] * 3:
                self.shell("dumpsys", "gfxinfo", self.package, "reset")
                switch(target)
                stats = self.shell("dumpsys", "gfxinfo", self.package, "framestats")
                frames = [tuple(map(int, row.split(",")[:3])) for row in stats.splitlines()
                          if re.match(r"^\d+,\d+,\d+,", row)]
                vsync = {ts for _, _, ts in frames if ts > 0}
                counts.append(len(vsync))
                gaps.append(max_gap(vsync))
                normal_gaps.append(max_gap(ts for flags, _, ts in frames if flags == 0 and ts > 0))
        finally:
            switch(initial)
        return (f"6 switches, original tab restored. Distinct Vsync timestamps {counts}, "
                f"max gaps (ms) all flags {gaps}, flag 0 only {normal_gaps}")

    def url_test(self):
        self.open_main()
        tree = self.wait_ui(lambda t: self.node(t, "stats") is not None
                            and self.node(t, "stats").get("enabled") == "true"
                            and self.node(t, "status") is not None)
        previous = self.visible_text(self.node(tree, "status"))
        self.tap_node(self.node(tree, "status"))
        observed = {"changed": False}
        def completed(t):
            status = self.node(t, "status")
            if status is None:
                return False
            text = self.visible_text(status)
            if text != previous:
                observed["changed"] = True
            return observed["changed"] and bool(re.search(r"\d+\s*(?:ms|毫秒)", text, re.I))
        try:
            result = self.wait_ui(completed, timeout=20)
        except Blocked as exc:
            raise Blocked("App URL result could not be read from MIUI UI automation") from exc
        text = self.visible_text(self.node(result, "status"))
        latency = re.search(r"(\d+)\s*(?:ms|毫秒)", text, re.I).group(1)
        return f"App connection test succeeded ({latency} ms)"

    def test_https(self, mixed_port, url, expected_status):
        target = urlsplit(url)
        if target.scheme != "https" or not target.hostname or target.username or target.password:
            raise ValueError("The HTTPS probe must be an HTTPS URL without credentials")
        local_port = int(self.call("forward", "tcp:0", f"tcp:{mixed_port}"))
        connection = None
        try:
            connection = http.client.HTTPConnection("127.0.0.1", local_port, timeout=15)
            connection.set_tunnel(target.hostname, target.port or 443)
            connection.connect()
            connection.sock = ssl.create_default_context().wrap_socket(
                connection.sock, server_hostname=target.hostname
            )
            path = target.path or "/"
            if target.query:
                path += "?" + target.query
            connection.request("GET", path, headers={"Host": target.netloc, "User-Agent": "NekoBox-regression"})
            response = connection.getresponse()
            if response.status != expected_status:
                raise RuntimeError(f"HTTPS probe returned {response.status}; expected {expected_status}")
            return f"HTTPS {response.status} through device mixed proxy"
        finally:
            if connection:
                connection.close()
            self.call("forward", "--remove", f"tcp:{local_port}")

    def traffic_display(self):
        tree = self.wait_ui(lambda t: self.node(t, "tx") is not None and self.node(t, "rx") is not None)
        if not all(self.node(tree, key).get("text", "").strip() for key in ("tx", "rx")):
            raise RuntimeError("Upload or download rate is empty")
        return "Upload and download rate fields are populated"

    def background(self):
        self.shell("input", "keyevent", "KEYCODE_HOME")
        time.sleep(5)
        if self.state() == "stopped":
            raise RuntimeError("Proxy service stopped in background")
        self.open_main()
        return "Proxy remained running after returning to the app"

    def wifi_reconnect(self):
        if not self.call("get-devpath").startswith("usb:"):
            raise Blocked("Wi-Fi reconnect requires a USB ADB connection")
        if self.shell("settings", "get", "global", "wifi_on") != "1":
            raise Blocked("Wi-Fi is not currently enabled")
        try:
            self.shell("svc", "wifi", "disable")
            time.sleep(4)
        finally:
            self.shell("svc", "wifi", "enable")
        deadline = time.monotonic() + 35
        while time.monotonic() < deadline:
            if "type: WIFI[], state: CONNECTED" in self.shell("dumpsys", "connectivity"):
                return self.url_test()
            time.sleep(1)
        raise RuntimeError("Wi-Fi did not reconnect within 35 seconds")

    def crash_markers(self):
        crash = self.call("logcat", "-b", "crash", "-d", "-v", "threadtime")
        events = self.call("logcat", "-b", "events", "-d", "-v", "threadtime", "am_anr:I", "am_crash:I", "*:S")
        package_pattern = re.compile(rf"(?<![\w.]){re.escape(self.package)}(?=[:\s,>]|$)")
        return Counter(line for line in (crash + "\n" + events).splitlines()
                       if package_pattern.search(line) and re.search(r"Process:|>>>|am_anr|am_crash", line))

    def install(self, apk):
        abis = self.shell("getprop", "ro.product.cpu.abilist")
        if "arm64-v8a" not in abis.split(","):
            raise Blocked("The built APK requires an arm64-v8a device")
        result = self.call("install", "-r", str(apk), timeout=180)
        if "Success" not in result:
            raise RuntimeError("ADB did not confirm successful APK installation")
        return "Updated the debug package with adb install -r"
