#!/usr/bin/env python3
"""KOVAN Android worker (Termux) - yalnızca Python standart kütüphanesi.

İlk çalıştırma (eşleştirme kodu KOVAN penceresinden alınır):
    python kovan_worker.py --url http://192.168.1.20:8000 --code ABCD-EFGH
Sonraki çalıştırmalar (token kaydedilir):
    python kovan_worker.py

Telefon ekranı kapalıyken çalışması için Termux'ta wake-lock alınır
(termux-wake-lock). Pil/ısı bilgisi için Termux:API uygulaması önerilir.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import platform
import random
import secrets
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

CAPS = ["pi_monte_carlo", "prime_count"]
DEFAULT_STATE = os.path.join(os.path.expanduser("~"), ".kovan_worker.json")
_termux_api_ok = True


# ----------------------------------------------------------------- ağ
def http(base, method, path, body=None, token=None, timeout=30):
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["X-Device-Token"] = token
    request = urllib.request.Request(
        base + path, data=data, method=method, headers=headers
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            return response.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as exc:
        raw = exc.read()
        try:
            return exc.code, (json.loads(raw) if raw else None)
        except ValueError:
            return exc.code, None
    except (urllib.error.URLError, OSError, ValueError) as exc:
        raise ConnectionError(str(exc)) from exc


# ------------------------------------------------------------ cihaz bilgisi
def run_cmd(args, timeout=4):
    try:
        out = subprocess.run(
            args, capture_output=True, text=True, timeout=timeout
        )
        return out.stdout.strip() if out.returncode == 0 else ""
    except (OSError, subprocess.SubprocessError):
        return ""


def is_android():
    return bool(os.environ.get("ANDROID_ROOT")) or os.path.exists(
        "/system/build.prop"
    )


def getprop(name):
    return run_cmd(["getprop", name]) if is_android() else ""


def detect_device_type():
    forced = os.environ.get("KOVAN_DEVICE_TYPE")
    if forced:
        return forced
    return "tablet" if "tablet" in getprop("ro.build.characteristics") else "phone"


def thermal_from_celsius(temp):
    if temp is None:
        return None
    if temp < 40:
        return "normal"
    if temp < 43:
        return "warm"
    if temp < 46:
        return "hot"
    return "critical"


def _read_text(path):
    try:
        with open(path, "r", encoding="utf-8") as stream:
            return stream.read().strip()
    except OSError:
        return ""


def read_battery():
    """{'level', 'charging', 'thermal'}; okunamayan alanlar None kalır."""
    global _termux_api_ok
    result = {"level": None, "charging": None, "thermal": None}

    if _termux_api_ok:
        raw = run_cmd(["termux-battery-status"])
        try:
            data = json.loads(raw)
            result["level"] = float(data["percentage"])
            result["charging"] = (
                data.get("status") in ("CHARGING", "FULL")
                or data.get("plugged", "UNPLUGGED") != "UNPLUGGED"
            )
            if data.get("temperature") is not None:
                result["thermal"] = thermal_from_celsius(float(data["temperature"]))
            return result
        except (ValueError, KeyError, TypeError):
            _termux_api_ok = False  # uygulama yok; bir daha deneme

    base = "/sys/class/power_supply/battery/"
    capacity = _read_text(base + "capacity")
    if capacity.isdigit():
        result["level"] = float(capacity)
        status = _read_text(base + "status")
        result["charging"] = status in ("Charging", "Full") if status else None
        temp = _read_text(base + "temp")
        try:
            result["thermal"] = thermal_from_celsius(int(temp) / 10.0)
        except ValueError:
            pass
    return result


def read_meminfo():
    total = available = None
    for line in _read_text("/proc/meminfo").splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[1].isdigit():
            if parts[0] == "MemTotal:":
                total = int(parts[1]) * 1024
            elif parts[0] == "MemAvailable:":
                available = int(parts[1]) * 1024
    if total is None or available is None or available > total:
        return None, None
    return total, available


def _cpu_times():
    parts = _read_text("/proc/stat").splitlines()[0].split()[1:]
    values = [int(item) for item in parts]
    idle = values[3] + (values[4] if len(values) > 4 else 0)
    return sum(values), idle


def read_cpu_usage():
    try:
        total1, idle1 = _cpu_times()
        time.sleep(0.2)
        total2, idle2 = _cpu_times()
    except (ValueError, IndexError):
        return None
    delta = total2 - total1
    if delta <= 0:
        return None
    return round(max(0.0, min(100.0, 100.0 * (1 - (idle2 - idle1) / delta))), 1)


def build_report(device_id, device_type):
    battery = read_battery()
    total, available = read_meminfo()
    android = is_android()
    model = getprop("ro.product.model")
    return {
        "device_id": device_id,
        "hostname": (model or socket.gethostname() or None),
        "operating_system": "Android" if android else (platform.system() or None),
        "os_version": (getprop("ro.build.version.release") or platform.release() or None),
        "architecture": platform.machine() or None,
        "processor_name": None,
        "cpu_cores": os.cpu_count() or None,
        "cpu_usage": read_cpu_usage(),
        "total_ram": total,
        "available_ram": available,
        "gpu_information": None,
        "supported_capabilities": CAPS,
        "device_type": device_type,
        "battery_level": battery["level"],
        "is_charging": battery["charging"],
        "thermal_status": battery["thermal"],
    }


# ------------------------------------------------------------------ görevler
def pi_monte_carlo(payload):
    samples = int(payload["samples"])
    rnd = random.Random(int(payload["seed"])).random
    started = time.perf_counter()
    inside = 0
    for _ in range(samples):
        x = rnd()
        y = rnd()
        if x * x + y * y <= 1.0:
            inside += 1
    return {
        "inside": inside,
        "samples": samples,
        "elapsed_seconds": round(time.perf_counter() - started, 3),
    }


def prime_count(payload):
    start, stop = int(payload["start"]), int(payload["stop"])
    started = time.perf_counter()
    limit = math.isqrt(stop) + 1
    small = bytearray([1]) * (limit + 1)
    small[0] = 0
    if limit >= 1:
        small[1] = 0
    for i in range(2, math.isqrt(limit) + 1):
        if small[i]:
            small[i * i :: i] = bytes(len(range(i * i, limit + 1, i)))

    segment = bytearray([1]) * (stop - start)
    for p in range(2, limit + 1):
        if not small[p]:
            continue
        first = max(p * p, ((start + p - 1) // p) * p)
        if first >= stop:
            continue
        segment[first - start :: p] = bytes(
            len(range(first - start, stop - start, p))
        )
    for n in (0, 1):
        if start <= n < stop:
            segment[n - start] = 0
    return {
        "count": sum(segment),
        "start": start,
        "stop": stop,
        "elapsed_seconds": round(time.perf_counter() - started, 3),
    }


HANDLERS = {"pi_monte_carlo": pi_monte_carlo, "prime_count": prime_count}


# ----------------------------------------------------------------- durum
def load_state(path):
    try:
        with open(path, "r", encoding="utf-8") as stream:
            data = json.load(stream)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def save_state(path, data):
    temporary = path + ".tmp"
    fd = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as stream:
        json.dump(data, stream)
    os.replace(temporary, path)


def pair(url, code, device_type, device_id=None):
    for _ in range(2):
        device_id = device_id or "phone-" + secrets.token_hex(3)
        status, data = http(
            url,
            "POST",
            "/workers/pair",
            {"code": code, "device": build_report(device_id, device_type)},
        )
        if status == 200:
            return data["token"], device_id
        if status == 409:
            device_id = None
            continue
        if status == 429:
            raise SystemExit("Çok fazla deneme. Bir dakika bekle.")
        raise SystemExit("Eşleştirme kodu geçersiz veya süresi dolmuş.")
    raise SystemExit("Cihaz kimliği çakıştı, tekrar dene.")


# ------------------------------------------------------------------ ana döngü
def main(argv=None):
    parser = argparse.ArgumentParser(description="KOVAN Android worker")
    parser.add_argument("--url", help="Controller adresi, ör. http://192.168.1.20:8000")
    parser.add_argument("--code", help="KOVAN penceresindeki eşleştirme kodu")
    parser.add_argument("--state", default=DEFAULT_STATE, help="Token dosyası")
    parser.add_argument("--no-wake-lock", action="store_true")
    args = parser.parse_args(argv)

    state = load_state(args.state)
    url = (args.url or state.get("url") or "").rstrip("/")
    if not url:
        raise SystemExit("--url gerekli (ör. --url http://192.168.1.20:8000)")
    device_type = detect_device_type()

    if args.code:
        token, device_id = pair(url, args.code, device_type, state.get("device_id"))
        save_state(args.state, {"url": url, "token": token, "device_id": device_id})
        print(f"Eşleşti: {device_id}")
    elif state.get("url") == url and state.get("token") and state.get("device_id"):
        token, device_id = state["token"], state["device_id"]
        print(f"Kayıtlı eşleşme kullanılıyor: {device_id}")
    else:
        raise SystemExit("İlk çalıştırmada --code gerekli.")

    if not args.no_wake_lock:
        if run_cmd(["termux-wake-lock"]) == "" and not os.environ.get("PREFIX"):
            pass  # Termux dışında anlamsız; sessizce geç
    stop = threading.Event()
    rejected = threading.Event()

    def beat():
        while not stop.is_set():
            try:
                status, _ = http(
                    url, "POST", "/workers/heartbeat",
                    {"device": build_report(device_id, device_type)}, token, timeout=15,
                )
                if status == 401:
                    rejected.set()
                    stop.set()
                    return
            except ConnectionError:
                pass
            stop.wait(5)

    heartbeat = threading.Thread(target=beat, daemon=True)
    heartbeat.start()
    print("Görev bekleniyor… (durdurmak için Ctrl+C)")
    done = 0
    offline_reported = False

    try:
        while not stop.is_set():
            try:
                status, task = http(url, "POST", "/workers/claim", None, token)
            except ConnectionError:
                if not offline_reported:
                    print("Bilgisayara ulaşılamıyor, tekrar denenecek…")
                    offline_reported = True
                stop.wait(3)
                continue
            offline_reported = False

            if status == 204:
                stop.wait(1.0)
                continue
            if status == 401:
                rejected.set()
                break
            if status != 200 or not task:
                stop.wait(2)
                continue

            handler = HANDLERS.get(task["task_type"])
            try:
                if handler is None:
                    raise ValueError("desteklenmeyen görev: " + task["task_type"])
                result, error, success = handler(task["payload"]), None, True
            except Exception as exc:  # görev hatası worker'ı düşürmesin
                result, error, success = None, str(exc)[:1000], False

            body = {
                "lease_id": task["lease_id"], "success": success,
                "result": result, "error": error, "retryable": False,
            }
            try:
                status, _ = http(
                    url, "POST", "/workers/tasks/%d/result" % task["id"],
                    body, token,
                )
            except ConnectionError:
                print("Sonuç gönderilemedi (görev başka cihaza verilebilir).")
                continue
            if success and status == 200:
                done += 1
                print("#%d %s tamam (%d görev)" % (task["id"], task["task_type"], done))
            elif status == 409:
                print("#%d sonucu reddedildi (süre dolmuş olabilir)" % task["id"])
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()

    if rejected.is_set():
        print("Token reddedildi. KOVAN penceresinden yeni kod alıp --code ile tekrar eşleş.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
