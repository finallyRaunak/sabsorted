#!/usr/bin/env python3
"""A made-up picture message server, on 127.0.0.1 only, which an emulator reaches as 10.0.2.2.

    mmsc.py [--port 0]

It keeps counts only and prints nothing of a message. Every number and text in it is made up.
The layouts are those of OMA-TS-MMS_ENC (the messages) and WAP-230-WSP, section 8 (the values).
"""

import argparse
import re
import struct
import sys
import threading
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SEND_REQ, SEND_CONF, NOTIFY_RESP, RETRIEVE_CONF, ACKNOWLEDGE = 0x80, 0x81, 0x83, 0x84, 0x85
# Header names, with their top bit set as they are written.
CONTENT_TYPE, DATE, FROM, MESSAGE_TYPE, VERSION, TO, TRANSACTION_ID = 0x84, 0x85, 0x89, 0x8C, 0x8D, 0x97, 0x98
STATUS, SUBJECT = 0x95, 0x96
RESPONSE_STATUS = 0x92
# Content types by their WSP short numbers.
TEXT_PLAIN, IMAGE_PNG, MULTIPART_MIXED, MULTIPART_RELATED = 0x83, 0xA0, 0xA3, 0xB3
UTF_8 = 0xEA
PART_LOCATION = 0x8E

SENDER = "+915550000002"
NUMBERS = ("+915550000003", "+915550000004", "+915550000005")
TEXT = "This is a made-up picture message."
MODES = ("normal", "slow", "status", "cut", "none")


def uintvar(number):
    octets = [number & 0x7F]
    number >>= 7
    while number:
        octets.append(0x80 | (number & 0x7F))
        number >>= 7
    return bytes(reversed(octets))


def value_length(number):
    return bytes([number]) if number < 31 else b"\x1f" + uintvar(number)


def text_string(value):
    data = value.encode("utf-8")
    # A first octet of 128 or more needs a quote before it.
    return (b"\x7f" if data[:1] >= b"\x80" else b"") + data + b"\x00"


def address(number):
    return text_string(number + "/TYPE=PLMN")


def png(width=16, height=16):
    """A small picture of one colour."""

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    rows = (b"\x00" + b"\x20\x60\xc0" * width) * height
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")


def part(content_type, data, name, charset=False):
    kind = bytes([content_type]) + (bytes([0x81, UTF_8]) if charset else b"")
    head = value_length(len(kind)) + kind + bytes([PART_LOCATION]) + text_string(name)
    return uintvar(len(head)) + uintvar(len(data)) + head + data


def multipart(parts):
    return uintvar(len(parts)) + b"".join(parts)


def start(kind, transaction_id):
    return bytes([MESSAGE_TYPE, kind, TRANSACTION_ID]) + text_string(transaction_id) + bytes([VERSION, 0x92])


def retrieve_conf(transaction_id, sender, to, parts, date=1_798_000_000, subject="Caf\u00e9"):
    """An m-retrieve-conf. Content-Type is its last header, as the standard requires."""
    who = b"\x80" + address(sender)
    head = start(RETRIEVE_CONF, transaction_id) + bytes([DATE, 4]) + date.to_bytes(4, "big")
    head += bytes([FROM]) + value_length(len(who)) + who
    head += b"".join(bytes([TO]) + address(number) for number in to)
    words = bytes([UTF_8]) + text_string(subject)
    head += bytes([SUBJECT]) + value_length(len(words)) + words
    return head + bytes([CONTENT_TYPE, MULTIPART_RELATED]) + multipart(parts)


def sample_message(transaction_id, people=1):
    """(the message, how many parts it has, the bytes in them)."""
    picture = png()
    text = TEXT.encode("utf-8")
    parts = [part(TEXT_PLAIN, text, "text.txt", charset=True), part(IMAGE_PNG, picture, "image.png")]
    return retrieve_conf(transaction_id, SENDER, NUMBERS[:people], parts), len(parts), len(text) + len(picture)


def send_conf(transaction_id):
    return start(SEND_CONF, transaction_id) + bytes([RESPONSE_STATUS, 0x80])


def send_request():
    """What the app writes for a text and a picture to three people, for its tests."""
    parts = [part(TEXT_PLAIN, b"Hi", "text.txt", charset=True), part(IMAGE_PNG, b"\x01\x02\x03", "image.png")]
    head = start(SEND_REQ, "T1") + bytes([FROM, 1, 0x81])
    head += b"".join(bytes([TO]) + address(number) for number in NUMBERS)
    return head + bytes([CONTENT_TYPE, MULTIPART_MIXED]) + multipart(parts)


def notify_response(transaction_id):
    """An m-notifyresp-ind that says the message was retrieved."""
    return start(NOTIFY_RESP, transaction_id) + bytes([STATUS, 0x81])


def acknowledge(transaction_id):
    """An m-acknowledge-ind, for a message fetched later."""
    return start(ACKNOWLEDGE, transaction_id)


def test_vectors():
    """The bytes the app's own tests hold as hex."""
    parts = [part(TEXT_PLAIN, b"Hi", "text.txt", charset=True), part(IMAGE_PNG, b"\x01\x02\x03", "image.png")]
    return {
        "RETRIEVED": retrieve_conf("R1", SENDER, NUMBERS[:2], parts),
        "SEND_REQUEST": send_request(),
        "NOTIFY_RESPONSE": notify_response("T1"),
        "ACKNOWLEDGEMENT": acknowledge("R1"),
    }


def headers(message):
    """The names of the headers up to Content-Type, as far as they can be read."""
    return [name for name, _ in header_values(message)]


def header_values(message):
    """[(name, bytes of the value)] of the headers up to Content-Type, as far as they can be read."""
    found, at = [], 0
    while at < len(message) and message[at] >= 0x80:
        name, start = message[at], at + 1
        at += 1
        if name == CONTENT_TYPE or at >= len(message):
            found.append((name, b""))
            break
        first = message[at]
        if first < 31:
            at += 1 + first
        elif first == 31:
            length, at = 0, at + 1
            while at < len(message):
                length = length << 7 | message[at] & 0x7F
                at += 1
                if message[at - 1] < 0x80:
                    break
            at += length
        elif first < 0x80:
            end = message.find(0, at)
            at = len(message) if end < 0 else end + 1
        else:
            at += 1
        found.append((name, message[start:at]))
    return found


def message_type(message):
    return message[1] if len(message) > 1 and message[0] == MESSAGE_TYPE else None


def _transaction_id(message):
    at = message.find(bytes([TRANSACTION_ID]))
    end = message.find(0, at + 1)
    return message[at + 1 : end].decode("ascii", "replace") if 0 <= at < end else "T"


class _Server(ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        pass  # A traceback could quote content. A connection the device dropped is not an error.


def recipients(message):
    """The numbers a send request names, in order of size."""
    values = [value for name, value in header_values(message) if name == TO]
    return sorted(number.decode() for value in values for number in re.findall(rb"\+?\d{5,}", value))


def carries(body, text, people):
    """Whether a send request is for these numbers alone and holds this text and one JPEG picture from its first
    bytes to its last."""
    if recipients(body) != sorted(people):
        return False
    start = body.find(b"\xff\xd8\xff")
    return text.encode("utf-8") in body and start >= 0 and body.find(b"\xff\xd9", start) > start


class Mmsc:
    """The server. Each message has its own mode: one of MODES."""

    def __init__(self, port=0, slow_seconds=15):
        self.slow_seconds = slow_seconds
        self.sends = []  # How many people each send request named.
        self.bodies = []  # Each send request as it came.
        self.acknowledgements = 0
        self._messages = {}
        self._fetches = {}
        self._released = threading.Event()
        self._lock = threading.Lock()
        self.handler = _handler(self)
        self._server = _Server(("127.0.0.1", port), self.handler)
        self.address, self.port = self._server.server_address[:2]

    def start(self):
        threading.Thread(target=self._server.serve_forever, daemon=True).start()
        return self

    def stop(self):
        self.release()
        self._server.shutdown()
        self._server.server_close()

    def url(self, key):
        """The address of a message, as the emulator reaches it."""
        return "http://10.0.2.2:%d/get/%s" % (self.port, key)

    @property
    def send_url(self):
        return "http://10.0.2.2:%d/send" % self.port

    def add(self, key, mode, body):
        if mode not in MODES:
            raise ValueError("No such mode")
        with self._lock:
            self._messages[key] = (mode, body)

    def set_mode(self, key, mode):
        self.add(key, mode, self._messages[key][1])

    def fetches(self, key):
        with self._lock:
            return self._fetches.get(key, 0)

    def release(self):
        """Drops every connection that is being left without an answer."""
        with self._lock:
            released, self._released = self._released, threading.Event()
        released.set()

    def _fetch(self, key):
        with self._lock:
            self._fetches[key] = self._fetches.get(key, 0) + 1
            return self._messages.get(key), self._released

    def _posted(self, body):
        kind = message_type(body)
        with self._lock:
            if kind == SEND_REQ:
                self.sends.append(headers(body).count(TO))
                self.bodies.append(body)
            elif kind in (NOTIFY_RESP, ACKNOWLEDGE):
                self.acknowledgements += 1
        return send_conf(_transaction_id(body)) if kind == SEND_REQ else b""


def _handler(server):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            """Nothing is printed."""

        def answer(self, body, sent=None, status=200):
            self.send_response(status)
            self.send_header("Content-Type", "application/vnd.wap.mms-message")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body if sent is None else body[:sent])
            self.close_connection = True

        def do_GET(self):
            message, released = server._fetch(self.path.rsplit("/", 1)[-1])
            if message is None:
                return self.answer(b"", status=404)
            mode, body = message
            if mode == "none":
                released.wait()
                self.close_connection = True
            elif mode == "status":
                self.answer(b"", status=500)
            elif mode == "cut":
                self.answer(body, sent=len(body) // 2)
            else:
                if mode == "slow":
                    released.wait(server.slow_seconds)
                self.answer(body)

        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
            self.answer(server._posted(body))

    return Handler


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--port", type=int, default=0)
    args = parser.parse_args(argv)
    server = Mmsc(args.port).start()
    server.add("a", "normal", sample_message("A1")[0])
    print("Listening on 127.0.0.1:%d; /get/a and /send. Stop with Ctrl-C." % server.port, flush=True)
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        server.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
