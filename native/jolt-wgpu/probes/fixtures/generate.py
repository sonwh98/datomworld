"""Deterministically regenerate replay-v1.bin using only the Python standard library."""
from pathlib import Path
import struct as s
p = lambda fmt, *v: s.pack('<' + fmt, *v)
records = [
    p('HqqBBBBfffff', 1, 0, -1, 1, 0, 1, 0, .1, .2, .3, 1., 1.),
    p('Hffffff', 3, 0., 0., 64., 64., 0., 1.),
    p('Hiiii', 4, 0, 0, 64, 64), p('Hq', 5, 1), p('HqQ', 6, 2, 0),
    p('HqBQ', 7, 3, 0, 0), p('HqI', 8, 4, 0), p('HBqq', 9, 0, 5, 6),
    p('HqII', 10, 7, 0, 9), p('HIII', 11, 3, 0, 1),
    p('HIIiI', 12, 3, 0, 0, 1), p('H', 2),
]
header = p('IQ', 1, 1)
frame = header + b''.join(records)
entries = [('all-opcodes', 0, frame)]
# Every byte prefix includes every record boundary, every partial field, and EOF.
for end in range(len(frame)):
    entries.append((f'prefix-{end:03}', 0 if end == 12 else -7, frame[:end]))
starts, pos = [], 12
for record in records:
    starts.append(pos)
    pos += len(record)
for kind, offsets in [('clear', [12+i for i in range(22, 42, 4)]),
                      ('viewport', [starts[1]+i for i in range(2, 26, 4)])]:
    for i, offset in enumerate(offsets):
        for label, bits in [('nan', 0x7fc00000), ('inf', 0x7f800000), ('neg-inf', 0xff800000)]:
            b = bytearray(frame); b[offset:offset+4] = p('I', bits)
            entries.append((f'{kind}-{i}-{label}', -7, b))
entries += [('unknown-opcode', -7, frame+p('H', 65535)),
            ('nested-pass', -7, header+records[0]+records[0]+records[-1]),
            ('unmatched-end', -7, header+records[-1]),
            ('outside-draw', -7, header+records[-3])]
for label, offset, blob in [
    ('slot-one', starts[7]+2, b'\x01'),
    ('index-format-two', starts[5]+10, b'\x02'),
    ('resource-zero', starts[3]+2, p('Q', 0)),
    ('resource-unsafe-integer', starts[3]+2, p('Q', 1 << 53)),
    ('request-zero', 4, p('Q', 0)),
    ('no-attachments', 12+2, p('q', -1)),
]:
    b = bytearray(frame); b[offset:offset+len(blob)] = blob
    entries.append((label, -7, b))
out = bytearray(b'JWC1' + p('I', len(entries)))
for name, expected, payload in entries:
    name = name.encode('ascii')
    out += p('HiI', len(name), expected, len(payload)) + name + payload
Path(__file__).with_name('replay-v1.bin').write_bytes(out)
print(f'cases={len(entries)} valid={sum(e==0 for _,e,_ in entries)} rejected={sum(e==-7 for _,e,_ in entries)} bytes={len(out)} frame_bytes={len(frame)} record_boundaries={len(starts)}')
