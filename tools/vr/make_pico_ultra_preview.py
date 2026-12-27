"""Generate an original low-poly PICO-shaped test render model. No external assets."""
import argparse
import json
import math
from pathlib import Path
import struct
import zlib

N = 16
TIP = (-0.0016, -0.0392, -0.0328)  # measured aim relative to OpenXR grip, metres
QX, QW = -.2924, .9563
TIP_X = math.degrees(2 * math.atan2(QX, QW))


def png(path, w, h, pixels):
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xffffffff)

    data = b"".join(b"\x00" + bytes(pixels(x, y)[c] for x in range(w) for c in range(3)) for y in range(h))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(data)) + chunk(b"IEND", b""))


def oval_rings(rings, axis="z"):
    """rings = (cx, cy, cz, rx, ry) triples in metres; sorted along chosen axis."""
    vertices, triangles = [], []
    for cx, cy, cz, rx, ry in rings:
        for i in range(N):
            a = i * math.tau / N
            u, v = math.cos(a) * rx, math.sin(a) * ry
            vertices.append((cx+u, cy+v, cz) if axis == "z" else (cx+u, cy, cz-v))
    for r in range(len(rings)-1):
        for i in range(N):
            j, a = (i+1) % N, r * N
            triangles.extend(((a+i, a+j, a+N+i), (a+j, a+N+j, a+N+i)))
    for i in range(1, N-1):
        start = (len(rings)-1)*N
        triangles.extend(((0, i+1, i), (start, start+i, start+i+1)))
    return vertices, triangles


def combine(parts):
    vertices, triangles = [], []
    for vv, ff in parts:
        base = len(vertices)
        vertices.extend(vv)
        triangles.extend(tuple(base+v for v in f) for f in ff)
    return vertices, triangles


def obj(path, part, mesh, material):
    vertices, faces = mesh
    library = "surface.mtl" if part.startswith("droiddeck_pico_ultra_") else path.stem + ".mtl"
    out = ["# SPDX-License-Identifier: CC0-1.0", "# Original stylized mesh; units metres.",
           "mtllib " + library, "o " + part]
    out += ["v %.6f %.6f %.6f" % v for v in vertices]
    out += ["vt .1 .1", "vt .9 .1", "vt .1 .9"]
    face_lines = []
    for i, (ia, ib, ic) in enumerate(faces):
        a, b, c = vertices[ia], vertices[ib], vertices[ic]
        d = tuple(b[j]-a[j] for j in range(3))
        e = tuple(c[j]-a[j] for j in range(3))
        n = (d[1]*e[2]-d[2]*e[1], d[2]*e[0]-d[0]*e[2], d[0]*e[1]-d[1]*e[0])
        length = math.sqrt(sum(v*v for v in n))
        assert length > 1.e-9
        out.append("vn %.6f %.6f %.6f" % tuple(v/length for v in n))
        face_lines.append("f " + " ".join(f"{j+1}/{uv}/{i+1}" for uv,j in enumerate((ia,ib,ic),1)))
    out += ["usemtl " + material] + face_lines
    path.write_text("\n".join(out) + "\n", encoding="ascii", newline="\n")
    path.with_name(library).write_text(f"newmtl {material}\nKd 1 1 1\nd 1.0\nillum 1\nmap_Kd {material}.png\n",
        encoding="ascii", newline="\n")


def shape(side):
    mirror = -1 if side == "left" else 1
    # Centroid at (0,0,0) is the runtime grip, not a CAD or mesh pivot. Unique ringless shell,
    # tapered handle, dark oval cap, static buttons, and subtly asymmetric thumb placement.
    shell = oval_rings([
        (0, .001, -.057, .015, .012), (0, .002, -.052, .023, .015),
        (mirror*.003, .006, -.035, .026, .019), (0, .003, -.015, .021, .017),
        (0, 0, .004, .017, .015), (0, -.002, .033, .016, .013),
        (.001*mirror, -.005, .061, .014, .013), (.001*mirror, -.007, .075, .010, .009),
        (.001*mirror, -.007, .080, .006, .006)])
    cap = oval_rings([(mirror*.002,.015,-.034,.023,.031),
                      (mirror*.002,.019,-.034,.024,.032),
                      (mirror*.002,.023,-.034,.022,.028)], "y")
    def button(x, z, r, high=.030):
        return oval_rings([(mirror*x,.022,z,r,r),(mirror*x,high-.002,z,r,r),
                          (mirror*x,high,z,r*.78,r*.78)], "y")
    joystick = button(-.008, -.033, .0073, .037)
    keys = combine([button(.011,-.040,.0047), button(.014,-.026,.0043),
                    button(-.003,-.053,.0031,.028)])
    trigger = oval_rings([(0,-.020,-.044,.010,.006), (0,-.027,-.037,.012,.007),
                         (0,-.028,-.027,.010,.006), (0,-.022,-.021,.007,.003)])
    accent = oval_rings([(mirror*.015,-.001,.007,.003,.008),
                        (mirror*.018,-.001,.016,.003,.009),
                        (mirror*.015,-.001,.026,.003,.007)])
    return {"body":(shell,"shell"), "cap":(cap,"dark"), "thumbstick":(joystick,"dark"),
            "buttons":(keys,"dark"), "trigger":(trigger,"accent"), "squeeze":(accent,"accent")}


def model(out, side):
    name = "droiddeck_pico_ultra_" + side
    folder = out / name
    folder.mkdir(exist_ok=True)
    models = shape(side)
    for part, (mesh, color) in models.items():
        obj(folder / (part + ".obj"), part, mesh, color)
    palette = {"shell": (218, 225, 234), "dark": (35, 43, 55), "accent": (67, 126, 143)}
    # Parent-name fallback for clients loading the entire model directly.
    # A single diffuse atlas color avoids optional multi-material parsing.
    obj(folder / (name+".obj"), name, combine([item[0] for item in models.values()]), "shell")
    for k, color in palette.items():
        png(folder/(k+".png"), 32, 32, lambda *_: color)
    mirror = 1 if side == "right" else -1
    def oval(x,y,cx,cy,rx,ry):
        return ((x-cx)/rx)**2 + ((y-cy)/ry)**2 <= 1
    def thumb(x,y):
        x = 64 + (x-64)*mirror
        if oval(x,y,58,34,5,6) or oval(x,y,70,37,3,3) or oval(x,y,72,47,3,3):
            return (73,117,133)
        if oval(x,y,64,41,14,18):
            return palette["dark"]
        if oval(x,y,64,43,18,21) or oval(x,y,61,77,10,34):
            return palette["shell"]
        return (22,31,44)
    png(folder/"thumb.png",128,128,thumb)
    def marker(position, rotation):
        return {"component_local":{"origin":list(position),"rotate_xyz":list(rotation)}}
    items = {part: {"filename":part+".obj"} for part in models}
    items.update({"tip":marker(TIP,(round(TIP_X,4),0,0)), "grip":marker((0,0,0),(0,0,0)),
                  "handgrip":marker((0,0,0),(0,0,0)), "base":marker((0,0,0),(0,0,0))})
    (folder/(name+".json")).write_text(json.dumps({"thumbnail":"thumb.png","components":items},indent=2)+"\n",
                                        encoding="ascii", newline="\n")


def validate(out):
    for side in ["left","right"]:
        name = "droiddeck_pico_ultra_"+side
        folder = out/name
        cfg=json.loads((folder/(name+".json")).read_text())
        c=cfg["components"]
        assert c["tip"]["component_local"]["origin"] == list(TIP)
        half=math.radians(c["tip"]["component_local"]["rotate_xyz"][0])/2
        norm=math.hypot(QX,QW)
        assert abs(math.sin(half)-QX/norm)<1e-6 and abs(math.cos(half)-QW/norm)<1e-6
        assert c["grip"]["component_local"]["origin"] == [0,0,0]
        assert (folder/cfg["thumbnail"]).read_bytes().startswith(b"\x89PNG\r\n\x1a\n")
        for part in list(c.values()) + [{"filename":name+".obj"}]:
            file=part.get("filename")
            if not file:
                continue
            lines=(folder/file).read_text().splitlines()
            v=[tuple(map(float,line.split()[1:])) for line in lines if line.startswith("v ")]
            faces=[line.split()[1:] for line in lines if line.startswith("f ")]
            assert 1<=len(v)<=65000 and len(faces)>0
            assert all(all(math.isfinite(k) and abs(k)<.095 for k in point) for point in v)
            assert all(len(f)==3 and all(1<=int(i.split("/")[0])<=len(v) for i in f) for f in faces)
            assert sum(line.startswith("o ") for line in lines)==1
            assert sum(line.startswith("usemtl ") for line in lines)==1
            assert sum(line.startswith("vn ") for line in lines)==len(faces)
            assert all([int(s.split("/")[1]) for s in face]==[1,2,3] for face in faces)
            first_face=next(i for i,line in enumerate(lines) if line.startswith("f "))
            assert max(i for i,line in enumerate(lines) if line.startswith("vn "))<first_face
            mtl=folder/next(line.split()[1] for line in lines if line.startswith("mtllib "))
            material=next(line.split()[1] for line in lines if line.startswith("usemtl "))
            mtl_text=mtl.read_text().splitlines()
            assert ("newmtl "+material) in mtl_text and "d 1.0" in mtl_text
            tex=folder/next(line.split()[1] for line in mtl_text if line.startswith("map_Kd "))
            assert tex.read_bytes().startswith(b"\x89PNG\r\n\x1a\n")
            # Verify all closed components wind outward (positive signed volume).
            parent=list(range(len(v)))
            def root(i):
                while parent[i]!=i:
                    i=parent[i]
                return i
            triangles=[tuple(int(x.split("/")[0])-1 for x in f) for f in faces]
            for a,b,c_ in triangles:
                parent[root(b)]=root(a)
                parent[root(c_)]=root(a)
            volumes={}
            for i,j,k in triangles:
                a,b,c_=(v[n] for n in (i,j,k))
                signed=sum(a[d]*(b[(d+1)%3]*c_[(d+2)%3]-b[(d+2)%3]*c_[(d+1)%3]) for d in range(3))
                r=root(i)
                volumes[r]=volumes.get(r,0.)+signed
            assert len(volumes)>0 and all(vol>1e-10 for vol in volumes.values()), (file,volumes)
        coords=[tuple(map(float,line.split()[1:])) for line in (folder/"body.obj").read_text().splitlines()
                if line.startswith("v ")]
        assert all(min(v[i] for v in coords)<0<max(v[i] for v in coords) for i in range(3))
    print("PASS: two OpenVR resources, all mesh refs, finite metre bounds, grip identity, calibrated tip quaternion")


if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output",type=Path)
    cli.add_argument("--verify-only",action="store_true")
    args=cli.parse_args()
    if not args.verify_only:
        args.output.mkdir(parents=True, exist_ok=True)
        for s in ["left","right"]:
            model(args.output,s)
    validate(args.output)
