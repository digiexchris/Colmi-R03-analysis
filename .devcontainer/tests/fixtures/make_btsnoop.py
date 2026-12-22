#!/usr/bin/env python3
"""make_btsnoop.py <out.btsnoop>: write a btsnoop file (the format of Android's
Bluetooth HCI snoop log) holding one HCI Reset command, for tshark."""
import struct
import sys

out = sys.argv[1]
header = b"btsnoop\0" + struct.pack(">II", 1, 1002)  # version 1, HCI UART (H4)
packet = bytes([0x01, 0x03, 0x0C, 0x00])  # H4 command: HCI_Reset (OGF 3, OCF 3)
timestamp = 0x00DCDDB30F2F8000  # microseconds since year 0 (2000-01-01)
flags = 0b10  # command, sent by host
record = struct.pack(">IIIIq", len(packet), len(packet), flags, 0, timestamp) + packet
with open(out, "wb") as f:
    f.write(header + record)
