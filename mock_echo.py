"""简单的回显服务，用于测试内网穿透。"""
import socket
import sys
import threading

def handle(conn):
    try:
        while True:
            data = conn.recv(4096)
            if not data:
                break
            print(f"[echo {conn.getpeername()}] recv {len(data)} bytes, echo back", flush=True)
            conn.sendall(b"echo:" + data)
    except Exception as e:
        print(f"[echo] error: {e}", flush=True)
    finally:
        conn.close()

def main(port):
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(("127.0.0.1", port))
    s.listen(64)
    print(f"[echo] listening on 127.0.0.1:{port}", flush=True)
    while True:
        conn, addr = s.accept()
        threading.Thread(target=handle, args=(conn,), daemon=True).start()

if __name__ == "__main__":
    main(int(sys.argv[1]) if len(sys.argv) > 1 else 19999)