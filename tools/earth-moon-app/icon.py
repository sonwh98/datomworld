"""Draw the launcher artwork without external assets or image packages."""
import math, pathlib, struct, zlib
size = 192
pixels = bytearray()
for y in range(size):
    pixels.append(0)
    for x in range(size):
        color = (8, 15, 37, 255)
        dx, dy = (x-82)/67, (y-100)/67
        r = dx*dx+dy*dy
        if r <= 1:
            light = .32+.68*max(0, -.5*dx-.45*dy+.74*math.sqrt(1-r))
            land = math.sin(dx*9+dy*4)+math.cos(dy*12-dx*3) > .5
            base = (63,166,95) if land else (34,112,222)
            if dy < -.82: base=(211,231,240)
            color = tuple(int(c*light) for c in base)+(255,)
        mx,my=(x-150)/25,(y-49)/25
        if mx*mx+my*my<=1:
            shade=.5+.5*max(0,-mx*.4-my*.4+.82*math.sqrt(max(0,1-mx*mx-my*my)))
            crater= .75 if ((x*13+y*7)%37)<7 else 1
            color=tuple(int(c*shade*crater) for c in (211,214,222))+(255,)
        pixels.extend(color)
def chunk(kind,data):
    return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data))
path=pathlib.Path(__file__).parent/'res/drawable/icon.png'
path.write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',size,size,8,6,0,0,0))+chunk(b'IDAT',zlib.compress(pixels,9))+chunk(b'IEND',b''))
