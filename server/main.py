"""Mayak relay: passes sealed blocks between paired phones. It cannot read them.

One port speaks both plain MQTT 3.1.1 (home network) and MQTT over WebSocket (behind an HTTPS address such as
Tailscale Funnel or a Cloudflare Tunnel). Only the topics of Mayak are accepted, only with the access key, and
nothing is kept longer than a day. No dependencies outside Python's standard library.
"""
import asyncio, base64, hashlib, hmac, json, os, re, secrets, signal, struct, time
from pathlib import Path

PORT = int(os.environ.get("PORT", "8810"))
HOME = Path(os.environ.get("MAYAK_DATA") or Path.home() / ".mayak")
KEEP = 24 * 3600
MAX_BLOCK, MAX_KEPT, MAX_LINES, PER_MINUTE = 8192, 5000, 200, 240
TOPIC = re.compile(r"mk1/[0-9a-f]{32}/[0-9a-f]{16}/[0-9a-f]{16}\Z")
FILTER = re.compile(r"mk1/([0-9a-f]{32})/#\Z")

lines: set["Line"] = set()
kept: dict[str, tuple[float, bytes]] = {}
changed = asyncio.Event()


def access_key() -> str:
    if os.environ.get("MAYAK_KEY"):
        return os.environ["MAYAK_KEY"]
    HOME.mkdir(parents=True, exist_ok=True)
    f = HOME / "key"
    if not f.exists():
        f.write_text(secrets.token_hex(12))
        f.chmod(0o600)
    return f.read_text().strip()


KEY = access_key()


class Gone(Exception):
    pass


class Raw:
    """MQTT straight on TCP."""

    def __init__(self, r, w, first=b""):
        self.r, self.w, self.buf = r, w, first

    async def more(self) -> bytes:
        data = await self.r.read(4096)
        if not data:
            raise Gone
        return data

    async def take(self, n: int) -> bytes:
        while len(self.buf) < n:
            self.buf += await self.more()
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    async def send(self, data: bytes):
        self.w.write(data)
        await self.w.drain()


class Web(Raw):
    """MQTT inside WebSocket frames."""

    async def raw(self, n):
        return await self.r.readexactly(n)

    async def more(self) -> bytes:
        while True:
            a, b = await self.raw(2)
            size = b & 127
            if size == 126:
                size = struct.unpack(">H", await self.raw(2))[0]
            elif size == 127:
                size = struct.unpack(">Q", await self.raw(8))[0]
            if size > MAX_BLOCK * 4 or not b & 128:
                raise Gone
            mask = await self.raw(4)
            data = bytes(c ^ mask[i & 3] for i, c in enumerate(await self.raw(size)))
            op = a & 15
            if op == 8:
                raise Gone
            if op == 9:
                self.frame(10, data)
            elif op in (0, 1, 2) and data:
                return data

    def frame(self, op, data):
        n = len(data)
        head = bytes([128 | op]) + (bytes([n]) if n < 126 else b"\x7e" + struct.pack(">H", n) if n < 65536 else b"\x7f" + struct.pack(">Q", n))
        self.w.write(head + data)

    async def send(self, data: bytes):
        self.frame(2, data)
        await self.w.drain()


def tail_address() -> str:
    """Our own address inside Tailscale, or nothing. No packet is sent: connecting a UDP socket only picks the route."""
    import socket
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("100.100.100.100", 53))
            ip = s.getsockname()[0]
        return ip if in_tailnet(ip) else ""
    except OSError:
        return ""


def in_tailnet(ip: str) -> bool:
    p = ip.split(".")
    return len(p) == 4 and p[0] == "100" and p[1].isdigit() and 64 <= int(p[1]) <= 127


def at_home(ip: str) -> bool:
    """Devices of this home network and of the owner's tailnet need no key. A tunnel comes from 127.0.0.1 and does."""
    p = ip.split(".")
    if len(p) != 4 or not all(x.isdigit() for x in p):
        return False
    a, b = int(p[0]), int(p[1])
    return in_tailnet(ip) or a == 10 or (a == 172 and 16 <= b <= 31) or (a == 192 and b == 168)


def packet(head: int, body: bytes) -> bytes:
    n, out = len(body), bytearray([head])
    while True:
        n, b = n >> 7, n & 127
        out.append(b | 128 if n else b)
        if not n:
            return bytes(out) + body


def text(b: bytes) -> bytes:
    return struct.pack(">H", len(b)) + b


class Line:
    def __init__(self, way: Raw):
        self.way, self.inboxes, self.idle, self.count, self.minute = way, set(), 60.0, 0, 0
        self.ids = 0

    async def read(self):
        head = (await self.way.take(1))[0]
        size = shift = 0
        while True:
            b = (await self.way.take(1))[0]
            size |= (b & 127) << shift
            if not b & 128:
                break
            shift += 7
            if shift > 21:
                raise Gone
        if size > MAX_BLOCK + 256:
            raise Gone
        return head, await self.way.take(size)

    async def hello(self) -> bool:
        head, b = await asyncio.wait_for(self.read(), 10)
        if head >> 4 != 1 or b[:7] != b"\x00\x04MQTT\x04":
            return False
        flags, keep = b[7], struct.unpack(">H", b[8:10])[0]
        at, parts = 10, []
        while at + 2 <= len(b):
            n = struct.unpack(">H", b[at:at + 2])[0]
            parts.append(b[at + 2:at + 2 + n])
            at += 2 + n
        good = flags & 0xC0 == 0xC0 and len(parts) >= 3 and hmac.compare_digest(parts[-1], KEY.encode())
        good = good or at_home((self.way.w.get_extra_info("peername") or ("",))[0])
        if not good:
            await asyncio.sleep(1.5)  # guessing the key has to be slow
        await self.way.send(packet(0x20, bytes([0, 0 if good else 5])))
        self.idle = min(max(keep, 20) * 1.5, 3600)
        return good

    async def deliver(self, topic: str, data: bytes, retained: bool):
        self.ids = self.ids % 60000 + 1
        try:
            await asyncio.wait_for(self.way.send(packet(0x32 | retained, text(topic.encode()) + struct.pack(">H", self.ids) + data)), 15)
        except Exception:
            self.way.w.close()

    async def run(self):
        while True:
            head, b = await asyncio.wait_for(self.read(), self.idle)
            kind = head >> 4
            if kind == 3:
                now = int(time.time() // 60)
                self.minute, self.count = now, self.count + 1 if now == self.minute else 1
                n = struct.unpack(">H", b[:2])[0]
                topic, at, qos = b[2:2 + n].decode("ascii", "replace"), 2 + n, head >> 1 & 3
                if qos:
                    pid, at = b[at:at + 2], at + 2
                data = b[at:]
                if self.count > PER_MINUTE or not TOPIC.match(topic) or len(data) > MAX_BLOCK or qos > 1:
                    raise Gone
                if head & 1:
                    if data and (topic in kept or len(kept) < MAX_KEPT):
                        kept[topic] = (time.time(), data)
                    elif not data:
                        kept.pop(topic, None)
                    changed.set()
                if qos:
                    await self.way.send(packet(0x40, pid))
                inbox = topic.split("/")[1]
                if data:
                    await asyncio.gather(*(l.deliver(topic, data, False) for l in list(lines) if inbox in l.inboxes))
            elif kind == 8:
                pid, at, codes, fresh = b[:2], 2, b"", []
                while at < len(b):
                    n = struct.unpack(">H", b[at:at + 2])[0]
                    m = FILTER.match(b[at + 2:at + 2 + n].decode("ascii", "replace"))
                    at += 3 + n
                    if m:  # a whole inbox by its secret name, never a wildcard over others
                        self.inboxes.add(m[1])
                        fresh.append(m[1])
                    codes += b"\x01" if m else b"\x80"
                await self.way.send(packet(0x90, pid + codes))
                for topic, (at_, data) in list(kept.items()):
                    if topic.split("/")[1] in fresh and time.time() - at_ < KEEP:
                        await self.deliver(topic, data, True)
            elif kind == 12:
                await self.way.send(b"\xd0\x00")
            elif kind == 14:
                raise Gone


async def visitor(r: asyncio.StreamReader, w: asyncio.StreamWriter):
    line = None
    try:
        first = await asyncio.wait_for(r.read(1), 10)
        if not first or len(lines) >= MAX_LINES:
            return
        if first == b"\x10":
            way = Raw(r, w, first)
        else:
            head = (first + await asyncio.wait_for(r.readuntil(b"\r\n\r\n"), 10)).decode("latin-1")
            fields = {k.strip().lower(): v.strip() for k, _, v in (h.partition(":") for h in head.split("\r\n")[1:])}
            if "websocket" not in fields.get("upgrade", "").lower() or "sec-websocket-key" not in fields:
                page = json.dumps({"mayak": "relay", "ok": True, "port": PORT, "tail": tail_address()}).encode()
                w.write(b"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: " + str(len(page)).encode() + b"\r\n\r\n" + page)
                await w.drain()
                return
            sign = base64.b64encode(hashlib.sha1((fields["sec-websocket-key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
            w.write(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {sign}\r\nSec-WebSocket-Protocol: mqtt\r\n\r\n".encode())
            await w.drain()
            way = Web(r, w)
        line = Line(way)
        if await line.hello():
            lines.add(line)
            await line.run()
    except (Gone, OSError, EOFError, asyncio.TimeoutError, asyncio.IncompleteReadError, asyncio.LimitOverrunError, struct.error, IndexError, ValueError):
        pass
    finally:
        lines.discard(line)
        w.close()


async def tidy():
    """Forgets old blocks and keeps the rest over a restart."""
    f = HOME / "kept.json"
    try:
        for t, (at, b) in json.loads(f.read_text()).items():
            if TOPIC.match(t):
                kept[t] = (at, base64.b64decode(b))
    except (OSError, ValueError):
        pass
    while True:
        try:
            await asyncio.wait_for(changed.wait(), 600)
            await asyncio.sleep(5)
        except asyncio.TimeoutError:
            pass
        changed.clear()
        for t in [t for t, (at, _) in kept.items() if time.time() - at > KEEP]:
            del kept[t]
        try:
            HOME.mkdir(parents=True, exist_ok=True)
            new = f.with_suffix(".new")
            new.write_text(json.dumps({t: (at, base64.b64encode(b).decode()) for t, (at, b) in kept.items()}))
            new.replace(f)
        except OSError as e:
            print("cannot save:", e, flush=True)


async def main():
    server = await asyncio.start_server(visitor, "0.0.0.0", PORT)
    keeper = asyncio.create_task(tidy())
    print(f"Mayak relay on port {PORT}\nAddress for the app at home:      mqtt://mayak:{KEY}@<phone-ip>:{PORT}\n"
          f"Address behind an HTTPS tunnel:   wss://mayak:{KEY}@<your-hostname>", flush=True)
    stop = asyncio.Event()
    for s in (signal.SIGINT, signal.SIGTERM):
        try:
            asyncio.get_running_loop().add_signal_handler(s, stop.set)
        except NotImplementedError:
            pass
    async with server:
        await stop.wait()
    keeper.cancel()


if __name__ == "__main__":
    asyncio.run(main())