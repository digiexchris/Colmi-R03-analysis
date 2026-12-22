#!/usr/bin/env python3
"""make_i2c_vcd.py <out.vcd> [address]: write a VCD capture of one I2C write
transaction (START, 7-bit address + W, ACK, STOP) for sigrok's I2C decoder.
The default address is 0x33, the VC30F's."""
import sys

out = sys.argv[1]
address = int(sys.argv[2], 0) if len(sys.argv) > 2 else 0x33
t = 0
lines = ["$timescale 1 us $end", "$scope module i2c $end",
         "$var wire 1 ! scl $end", "$var wire 1 \" sda $end",
         "$upscope $end", "$enddefinitions $end"]
scl, sda = 1, 1


def emit(new_scl=None, new_sda=None, step=5):
    global t, scl, sda
    t += step
    if new_scl is not None:
        scl = new_scl
    if new_sda is not None:
        sda = new_sda
    lines.append(f"#{t}")
    lines.append(f"{scl}!")
    lines.append(f"{sda}\"")


emit(1, 1)
emit(new_sda=0)          # START: SDA falls while SCL is high
emit(new_scl=0)
byte = (address << 1) | 0  # write
for bit in range(7, -1, -1):
    emit(new_sda=(byte >> bit) & 1)
    emit(new_scl=1)
    emit(new_scl=0)
emit(new_sda=0)          # ACK from the target
emit(new_scl=1)
emit(new_scl=0)
emit(new_sda=0)
emit(new_scl=1)
emit(new_sda=1)          # STOP: SDA rises while SCL is high
emit(step=20)
with open(out, "w", encoding="ascii") as f:
    f.write("\n".join(lines) + "\n")
