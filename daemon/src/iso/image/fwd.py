"""An isolated session's hook forwarder: Claude Code's hooks call http://127.0.0.1:47322/hooks/<secret> in the
container; each connection is passed, byte for byte, to the server's socket for this session at
/run/hn/hooks.sock (a folder mounted read-only). It runs as the session's user and holds nothing else."""
import socket
import threading

LISTEN = ("127.0.0.1", 47322)
SOCK = "/run/hn/hooks.sock"
MAX_OPEN = 16
slots = threading.BoundedSemaphore(MAX_OPEN)


def pipe(src, dst):
    try:
        while True:
            data = src.recv(65536)
            if not data:
                break
            dst.sendall(data)
    except OSError:
        pass
    finally:
        try:
            dst.shutdown(socket.SHUT_WR)
        except OSError:
            pass


def serve(conn):
    try:
        up = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        up.settimeout(None)
        up.connect(SOCK)
    except OSError:
        conn.close()
        slots.release()
        return
    t = threading.Thread(target=pipe, args=(up, conn), daemon=True)
    t.start()
    pipe(conn, up)
    t.join(timeout=700)
    up.close()
    conn.close()
    slots.release()


def main():
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(LISTEN)
    srv.listen(32)
    while True:
        conn, _ = srv.accept()
        if not slots.acquire(blocking=False):
            conn.close()
            continue
        threading.Thread(target=serve, args=(conn,), daemon=True).start()


if __name__ == "__main__":
    main()
