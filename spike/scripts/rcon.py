"""Minimal RCON client. Usage: rcon.py <port> <password> <command> [<command> ...]"""
import socket, struct, sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def packet(rid, ptype, body):
    data = struct.pack("<ii", rid, ptype) + body.encode("utf-8") + b"\x00\x00"
    return struct.pack("<i", len(data)) + data


def read(sock):
    raw = b""
    while len(raw) < 4:
        chunk = sock.recv(4 - len(raw))
        if not chunk:
            raise ConnectionError("closed")
        raw += chunk
    (length,) = struct.unpack("<i", raw)
    data = b""
    while len(data) < length:
        chunk = sock.recv(length - len(data))
        if not chunk:
            raise ConnectionError("closed")
        data += chunk
    rid, ptype = struct.unpack("<ii", data[:8])
    return rid, ptype, data[8:-2].decode("utf-8", "replace")


def main():
    port, password, cmds = int(sys.argv[1]), sys.argv[2], sys.argv[3:]
    with socket.create_connection(("127.0.0.1", port), timeout=120) as s:
        s.sendall(packet(1, 3, password))
        rid, _, _ = read(s)
        if rid == -1:
            sys.exit("rcon auth failed")
        for i, c in enumerate(cmds, start=2):
            s.sendall(packet(i, 2, c))
            try:
                _, _, body = read(s)
            except (ConnectionError, socket.timeout) as e:
                body = f"<no reply: {e}>"
            print(f"> {c}\n{body}")


if __name__ == "__main__":
    main()
