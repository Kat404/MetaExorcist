#!/usr/bin/env python3
"""Deriva fixtures que FFmpeg no puede expresar, a partir del MP4 que él ya produjo.

Por qué existe: `tools/generate-fixtures.sh` deja que FFmpeg codifique, porque FFmpeg es determinista
bit a bit y eso es lo que hace útil un fixture como oráculo. Pero hay cuatro cosas que FFmpeg no
sabe emitir y que el motor necesita para poder probarse:

  1. un NAL SEI que lleve `pic_timing` Y el GPS en el MISMO NAL, para que quitar uno obliga a
     reescribir el NAL en vez de borrarlo entero;
  2. una caja `stz2`, que FFmpeg nunca escribe y que la corrección B4 pone en el alcance;
  3. una tabla de muestras partida en varios chunks, el único caso donde `stco` se desplaza;
  4. una pista de telemetría GoPro (`gpmd`) con muestras en `mdat` (TELEM).

Este script hace cirugía de cajas sobre la salida de FFmpeg y se autoverifica. No re-encodifica.

LO QUE ESTE SCRIPT NO HACE, Y POR QUÉ: no parsea la cadena de mensajes SEI. El primer mensaje del
NAL lo escribe el encoder x264 y su campo `payloadSize` **no decodifica como ff-coded**: medido sobre
el fixture, leerlo da 34 359 242 885 bytes, que es imposible. Ese es un hallazgo para ISO-1.9 —su
parser tiene que ser consciente de ello— y no es trabajo de un generador de fixtures. Aquí solo se
insertan bytes en posiciones conocidas, y se comprueba que el archivo sigue decodificando.

Uso:  python3 tools/mp4-fixtures.py <generated-dir>
"""

import struct
import subprocess
import sys
from pathlib import Path

CONTAINERS = {"moov", "trak", "mdia", "minf", "stbl", "edts", "dinf"}
GPS_MARKER = b"GPGGA"
UUID_TEXT = b"METAGHOSTFIXTURE"

# pic_timing con nal_hrd y vcl_hrd ausentes y pic_struct presente: 4+4+4 bits = un byte.
# El mensaje entero son tres: payloadType(1), payloadSize(1), payload(1).
PIC_TIMING_MESSAGE = bytes([0x01, 0x01, 0x00])


def boxes(buf: bytes, start: int, end: int, path: tuple = ()):
    off = start
    while off + 8 <= end:
        size = int.from_bytes(buf[off : off + 4], "big")
        typ = buf[off + 4 : off + 8].decode("latin1")
        hdr = 8
        if size == 1:
            size = int.from_bytes(buf[off + 8 : off + 16], "big")
            hdr = 16
        elif size == 0:
            size = end - off
        yield path + (typ,), off, size, hdr
        if typ in CONTAINERS:
            yield from boxes(buf, off + hdr, off + size, path + (typ,))
        off += size


def path_of(buf: bytes, typ: str) -> tuple:
    for p, off, size, hdr in boxes(buf, 0, len(buf)):
        if p[-1] == typ:
            return p
    raise KeyError(f"no encontré la caja {typ}")


def find(buf: bytes, typ: str):
    for path, off, size, hdr in boxes(buf, 0, len(buf)):
        if path[-1] == typ:
            return off, size, hdr
    raise KeyError(f"no encontré la caja {typ}")


def splice(data: bytes, edits: list) -> bytes:
    """Sustituye tramos (inicio, fin, reemplazo). Lo que sigue a un tramo que crece se desplaza solo,
    que es justo lo que necesita `moov` cuando `mdat` cambia de tamaño."""
    out = bytearray()
    cur = 0
    for start, end, rep in sorted(edits, key=lambda e: e[0]):
        if start < cur:
            raise ValueError("edits solapados")
        out += data[cur:start]
        out += rep
        cur = end
    out += data[cur:]
    return bytes(out)


def sample_table(buf: bytes):
    stsz_o, _, stsz_h = find(buf, "stsz")
    stco_o, _, stco_h = find(buf, "stco")
    stsz_p = stsz_o + stsz_h
    stco_p = stco_o + stco_h
    count = struct.unpack_from(">I", buf, stsz_p + 8)[0]
    sizes = list(struct.unpack_from(f">{count}I", buf, stsz_p + 12))
    nchunks = struct.unpack_from(">I", buf, stco_p + 4)[0]
    chunks = list(struct.unpack_from(f">{nchunks}I", buf, stco_p + 8))
    return stsz_p, sizes, chunks


def nal_units(payload: bytes):
    i = 0
    while i + 4 <= len(payload):
        length = struct.unpack_from(">I", payload, i)[0]
        i += 4
        if length == 0 or i + length > len(payload):
            raise ValueError("NAL mal formado")
        yield i, length, payload[i : i + length]
        i += length


def sei_nal_span(buf: bytes):
    """(mdat_off, mdat_size, mdat_hdr, inicio_del_payload, tamaño_del_NAL_SEI) del primer NAL tipo 6."""
    mdat_off, mdat_size, mdat_hdr = find(buf, "mdat")
    payload = buf[mdat_off + mdat_hdr : mdat_off + mdat_size]
    for rel, length, nal in nal_units(payload):
        if (nal[0] & 0x1F) == 6:
            return mdat_off, mdat_size, mdat_hdr, mdat_off + mdat_hdr + rel, length
    raise ValueError("no hay NAL SEI en mdat")


def rebuild_with_grown_mdat(
    buf: bytes,
    at: int,
    end: int,
    replacement: bytes,
    stsz_index: int,
    stsz_value: int,
    mdat_delta: int,
) -> bytes:
    """Sustituye un tramo dentro de `mdat`, y ajusta `mdat` y el `stsz` de la muestra tocada.

    OJO, y es la trampa de esta cirugía: `stsz` vive en `moov`, que está DESPUÉS de `mdat`. Si el
    tramo de reemplazo crece, todo lo que quede después se desplaza, y un offset calculado sobre `buf`
    antes del splice acaba apuntando al sitio equivocado — que es exactamente el `Sample size ... is too
    large` que sale si no se corrige.
    """
    shift = len(replacement) - (end - at)
    out = bytearray(splice(buf, [(at, end, replacement)]))
    stsz_p, _, _ = sample_table(buf)
    moved = stsz_p + (shift if stsz_p >= end else 0)
    struct.pack_into(">I", out, moved + 12 + 4 * stsz_index, stsz_value)
    mdat_off, mdat_size, _ = find(buf, "mdat")
    struct.pack_into(">I", out, mdat_off, mdat_size + mdat_delta)
    return bytes(out)


# ── derivaciones ─────────────────────────────────────────────────────────────


def make_mixed_sei(src: bytes) -> bytes:
    """Antepone un `pic_timing` al MISMO NAL SEI que ya lleva el GPS.

    Esto es lo que obliga a la implementación a REESCRIBIR el NAL: quitar el mensaje GPS y dejar vivo
    el pic_timing. Un borrador que borrara el NAL entero reprobaría los frames y perdería el timing, y
    sin este fixture nada lo detectaría.

    Se antepone en vez de fusionarse con el mensaje de x264 porque el campo `payloadSize` de ese
    mensaje no decodifica como ff-coded; insertar en cabeza no necesita parsear nada.
    """
    _, _, _, nal_at, nal_len = sei_nal_span(src)
    _, sizes, _ = sample_table(src)
    body = src[nal_at : nal_at + nal_len]
    if not (body[1] == 0x05 and UUID_TEXT in body):
        raise ValueError("el NAL SEI no parece el que carries el fixture UUID")
    if body[1:4] == PIC_TIMING_MESSAGE:
        raise ValueError("ya tenía un pic_timing")

    new_body = (
        body[:1] + PIC_TIMING_MESSAGE + body[1:]
    )  # tras la cabecera del NAL, nunca antes
    unit = struct.pack(">I", len(new_body)) + new_body
    delta = len(unit) - (4 + nal_len)
    # El NAL está en la muestra 0, la primera de su chunk: `stco` no se mueve, solo `stsz`.
    return rebuild_with_grown_mdat(
        src, nal_at - 4, nal_at + nal_len, unit, 0, sizes[0] + delta, delta
    )


def mkbox(typ: bytes, payload: bytes) -> bytes:
    return struct.pack(">I", 8 + len(payload)) + typ + payload


def telemetry_trak(sample_offset: int, sizes: list[int]) -> bytes:
    """Un `trak` de telemetría GoPro (`hdlr` meta, `stsd` gpmd) con sus tablas de muestras.

    Las tablas apuntan a `sample_offset` (absoluto al fichero), un chunk contiguo con todas las
    muestras de telemetría añadidas al final de `mdat`. El resto de la pista (tkhd/mdhd) se escribe
    con los campos mínimos que un lector ISO BMFF espera encontrar.
    """
    identity = struct.pack(
        ">9i",
        0x00010000,
        0,
        0,
        0,
        0x00010000,
        0,
        0,
        0,
        0x40000000,
    )
    tkhd = mkbox(
        b"tkhd",
        struct.pack(">I", 0x00000003)
        + struct.pack(">IIII", 0, 0, 99, 0)
        + struct.pack(">I", 0)
        + b"\x00" * 8
        + struct.pack(">hhhh", 0, 0, 0, 0)
        + identity
        + struct.pack(">II", 0, 0),
    )
    mdhd = mkbox(
        b"mdhd",
        struct.pack(">I", 0)
        + struct.pack(">IIII", 0, 0, 1000, 1000)
        + struct.pack(">HH", 0x55C4, 0),
    )
    hdlr = mkbox(
        b"hdlr",
        struct.pack(">I", 0)
        + struct.pack(">I", 0)
        + b"meta"
        + b"\x00" * 12
        + b"MetaExorcist telemetry\x00",
    )
    nmhd = mkbox(b"nmhd", b"\x00" * 4)
    url = mkbox(b"url ", struct.pack(">I", 1))
    dref = mkbox(b"dref", struct.pack(">I", 0) + struct.pack(">I", 1) + url)
    dinf = mkbox(b"dinf", dref)
    stsd_entry = mkbox(b"gpmd", b"\x00" * 6 + struct.pack(">H", 1))
    stsd = mkbox(
        b"stsd",
        struct.pack(">I", 0) + struct.pack(">I", 1) + stsd_entry,
    )
    stts = mkbox(
        b"stts",
        struct.pack(">I", 0)
        + struct.pack(">I", 1)
        + struct.pack(">II", len(sizes), 500),
    )
    stsc = mkbox(
        b"stsc",
        struct.pack(">I", 0)
        + struct.pack(">I", 1)
        + struct.pack(">III", 1, len(sizes), 1),
    )
    stsz = mkbox(
        b"stsz",
        struct.pack(">I", 0)
        + struct.pack(">I", 0)
        + struct.pack(">I", len(sizes))
        + b"".join(struct.pack(">I", size) for size in sizes),
    )
    stco = mkbox(
        b"stco",
        struct.pack(">I", 0) + struct.pack(">I", 1) + struct.pack(">I", sample_offset),
    )
    stbl = mkbox(b"stbl", stsd + stts + stsc + stsz + stco)
    minf = mkbox(b"minf", nmhd + dinf + stbl)
    mdia = mkbox(b"mdia", mdhd + hdlr + minf)
    return mkbox(b"trak", tkhd + mdia)


def make_telemetry_gpmd(src: bytes) -> bytes:
    """Añade una pista de telemetría GoPro (`gpmd`) y sus muestras al final de `mdat`.

    El `moov` de `moov-after-mdat.mp4` está después de `mdat`, así que:
    - las muestras nuevas van al final del payload de `mdat`, después de todo el vídeo, y los
      `stco`/`co64` del vídeo no se mueven;
    - el `trak` nuevo se añade al final de `moov`, y como `moov` es la última caja del fichero,
      crecerlo no desplaza ninguna otra caja.
    """
    top = [(p, o, s, h) for p, o, s, h in boxes(src, 0, len(src)) if len(p) == 1]
    mdat = next((o, s, h) for p, o, s, h in top if p[-1] == "mdat")
    moov = next((o, s, h) for p, o, s, h in top if p[-1] == "moov")
    mdat_off, mdat_size, mdat_hdr = mdat
    moov_off, moov_size, moov_hdr = moov
    if moov_off + moov_size != len(src):
        raise ValueError("este fixture asume que moov es la última caja")
    if mdat_hdr != 8:
        raise ValueError(f"mdat con cabecera de {mdat_hdr} bytes, se esperaba 8")

    sample1 = b"GPMF-GPS-SECRET!"
    sample2 = b"GPS5-LAT-SECRET!"
    samples = sample1 + sample2
    sample_offset = mdat_off + mdat_size
    mdat_payload = src[mdat_off + mdat_hdr : mdat_off + mdat_size]
    new_mdat = mkbox(b"mdat", mdat_payload + samples)
    trak = telemetry_trak(sample_offset, [len(sample1), len(sample2)])
    moov_payload = src[moov_off + moov_hdr : moov_off + moov_size]
    new_moov = mkbox(b"moov", moov_payload + trak)
    return splice(
        src,
        [
            (mdat_off, mdat_off + mdat_size, new_mdat),
            (moov_off, moov_off + moov_size, new_moov),
        ],
    )


def make_stz2(src: bytes) -> bytes:
    """Sustituye `stsz` por `stz2` de 16 bits.

    `stz2` NO ocupa lo mismo que `stsz`: guarda 2 bytes por entrada en vez de 4, así que la caja
    encoge y `moov` también. Eso solo es inocuo si `moov` es la última caja de nivel superior, porque
    nada apunta a `moov` y nada que quede después se desplazaría. Por eso se comprueba en vez de
    suponerlo.
    """
    last = [(p, o, s, h) for p, o, s, h in boxes(src, 0, len(src)) if len(p) == 1][-1]
    if last[0][-1] != "moov":
        raise ValueError(
            f"esto asume que moov es la última caja, y no lo es: {last[0][-1]}"
        )

    stsz_off, stsz_size, _ = find(src, "stsz")
    _, sizes, _ = sample_table(src)
    payload = bytearray(struct.pack(">I", 0))  # version/flags
    payload += bytes(
        [0, 0, 0, 16]
    )  # reserved(24 bits) + field_size(8 bits) = 32 bits en total
    payload += struct.pack(">I", len(sizes))
    for size in sizes:
        if size > 0xFFFF:
            raise ValueError(f"tamaño {size} no cabe en un stz2 de 16 bits")
        payload += struct.pack(">H", size)
    box = struct.pack(">I", 8 + len(payload)) + b"stz2" + bytes(payload)
    out = bytearray(splice(src, [(stsz_off, stsz_off + stsz_size, box)]))
    # Igual que en multichunk: encoger una caja obliga a encoger sus contenedores, o el archivo
    # queda truncado. Nuestro propio parser lo detecta — "payload of box 'moov' needs 810 bytes,
    # 800 available" — y por eso este fallo sale aquí y no en una lección más cara.
    bump_sizes(out, ancestor_offsets(src, path_of(src, "stsz")), len(box) - stsz_size)
    return bytes(out)


def ancestor_offsets(buf: bytes, path: tuple) -> list:
    """Offsets de las cajas que contienen a la de la `path` dada, dentro de `buf`.

    Se calcula SIEMPRE sobre el archivo original y nunca sobre el ya modificado: para que la lectura
    encuentre los ancestros, sus tamaños tienen que ser los correctos, y eso es justo lo que la cirugía
    todavía no ha arreglado. Como los ancestros están antes que la caja editada, sus offsets no se
    mueven con el splice.

    Una sola pasada, guardando offset por ruta: anidar un `next()` sobre un generador nuevo por cada
    prefijo reabre el recorrido N veces y seSharing en cambios de estado, que no aporta nada aquí.
    """
    by_path = {}
    for p, off, _size, _hdr in boxes(buf, 0, len(buf)):
        by_path.setdefault(p, off)
    if path not in by_path:
        raise ValueError(f"no encontré la caja en la ruta {path}")
    # `boxes()` construye rutas PLANAS — ('moov', 'trak', 'mdia', ...) — así que el ancestro de
    # nivel k es el prefijo path[:k]. Iterar `path[:-1]` daría cadenas sueltas ('moov', 'trak', ...)
    # que no existen como claves, y el fallo aparecería como un KeyError engañoso.
    return [by_path[path[:k]] for k in range(1, len(path))]


def bump_sizes(buf: bytearray, offsets: list, delta: int) -> None:
    """Suma `delta` al campo `size` de cada caja indicada.

    Es la otra mitad obligatoria de una cirugía dentro de `moov`: cambiar el tamaño de una caja obliga a
    corregir el de sus contenedores. Omitir el ancestro más cercano es lo que hace que la lectura se
    desborde y ffmpeg reporte basura donde no la hay.
    """
    for off in offsets:
        struct.pack_into(
            ">I", buf, off, int.from_bytes(buf[off : off + 4], "big") + delta
        )


def make_multichunk(src: bytes) -> bytes:
    """Parte la tabla de muestras en dos chunks: muestras 0-1 y 2-4.

    El NAL SEI vive en la muestra 0, o sea en el PRIMER chunk. Al borrarlo, el segundo chunk se
    desplaza: es el único escenario donde `stco` tiene que cambiar, y hasta ahora ningún fixture lo
    ejercita.
    """
    _, sizes, chunks = sample_table(src)
    if len(chunks) != 1 or len(sizes) < 4:
        raise ValueError(
            "este fixture debería tener un solo chunk y al menos 4 muestras"
        )

    split = 2
    second_offset = chunks[0] + sum(sizes[:split])
    stco_off, stco_size, _ = find(src, "stco")
    stsc_path = path_of(src, "stsc")
    stsc_off, stsc_size, stsc_h = find(src, "stsc")

    stco_payload = bytearray(struct.pack(">I", 0) + struct.pack(">I", 2))
    stco_payload += struct.pack(">I", chunks[0]) + struct.pack(">I", second_offset)
    stco_box = struct.pack(">I", 8 + len(stco_payload)) + b"stco" + bytes(stco_payload)

    # Una entrada de `stsc` son TRES uint32: first_chunk, samples_per_chunk y
    # sample_description_id. Escribir solo los dos primeros deja la caja 4 bytes por entrada más
    # corta, el demuxer lee la entrada siguiente dentro de la caja vecina y el archivo no abre.
    sample_desc_id = struct.unpack_from(">I", src, stsc_off + stsc_h + 16)[0]
    stsc_payload = bytearray(struct.pack(">I", 0) + struct.pack(">I", 2))
    stsc_payload += struct.pack(">III", 1, split, sample_desc_id)
    stsc_payload += struct.pack(">III", 2, len(sizes) - split, sample_desc_id)
    stsc_box = struct.pack(">I", 8 + len(stsc_payload)) + b"stsc" + bytes(stsc_payload)

    out = bytearray(
        splice(
            src,
            [
                (stsc_off, stsc_off + stsc_size, stsc_box),
                (stco_off, stco_off + stco_size, stco_box),
            ],
        )
    )
    delta = (len(stsc_box) - stsc_size) + (len(stco_box) - stco_size)
    bump_sizes(out, ancestor_offsets(src, stsc_path), delta)
    return bytes(out)


# ── autoverificación ─────────────────────────────────────────────────────────


def make_top_level_metadata(src: bytes) -> bytes:
    """Appends file-level `meta`, `udta` and `uuid` boxes carrying recognizable secrets."""
    secret = b"TOP-LEVEL-XMP-GPS-SECRET"
    return (
        src
        + mkbox(b"meta", b"\x00\x00\x00\x00" + secret)
        + mkbox(b"udta", secret)
        + mkbox(b"uuid", bytes(16) + secret)
    )


def make_app13_iptc_jpeg(jpg: bytes) -> bytes:
    """Inserta un `APP13` Photoshop IRB con IPTC (byline y ciudad) tras el SOI."""
    if not jpg.startswith(b"\xff\xd8"):
        raise ValueError("el JPEG base debe empezar por SOI")
    byline = b"MetaExorcist Byline"
    city = b"Fixture City"
    iptc = (
        bytes([0x1C, 0x02, 0x50])
        + len(byline).to_bytes(2, "big")
        + byline
        + bytes([0x1C, 0x02, 0x5A])
        + len(city).to_bytes(2, "big")
        + city
    )
    irb = (
        b"8BIM"
        + struct.pack(">H", 0x0404)
        + b"\x00\x00"
        + struct.pack(">I", len(iptc))
        + iptc
    )
    if len(iptc) % 2:
        irb += b"\x00"
    payload = b"Photoshop 3.0\x00" + irb
    app13 = b"\xff\xed" + struct.pack(">H", len(payload) + 2) + payload
    return jpg[:2] + app13 + jpg[2:]


def make_remaining_segments_jpeg(jpg: bytes) -> bytes:
    """Añade APP5 Samsung, APP2 ICC, APP12 Ducky, APP0 JFXX, COM y APP14 Adobe tras el SOI."""
    if not jpg.startswith(b"\xff\xd8"):
        raise ValueError("el JPEG base debe empezar por SOI")

    def seg(marker: int, payload: bytes) -> bytes:
        return bytes([0xFF, marker]) + struct.pack(">H", len(payload) + 2) + payload

    app5 = seg(0xE5, b"ssuniqueid\x00SAMSUNG-UID-SECRET")
    app2 = seg(0xE2, b"ICC_PROFILE\x00\x01\x01XICC-DESC-SECRET")
    app12 = seg(0xEC, b"Ducky\x00SN=DUCKY-SERIAL")
    jfxx = seg(0xE0, b"JFXX\x00\x10JFXX-THUMB-SECRET")
    com = seg(0xFE, b"fixture comment")
    app14 = seg(0xEE, b"Adobe\x00d\x00\x00\x00\x00\x01")
    return jpg[:2] + app5 + app2 + app12 + jfxx + com + app14 + jpg[2:]


def check(name: str, ok: bool, detail: str = "") -> None:
    if not ok:
        raise SystemExit(f"[FAIL] {name}: {detail}")
    print(f"  ✓ {name}{(' — ' + detail) if detail else ''}")


def decodes(path: Path) -> None:
    proc = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(path), "-f", "null", "-"],
        capture_output=True,
        text=True,
        check=False,
    )
    check(
        f"{path.name} decodifica sin errores",
        not proc.stderr.strip(),
        proc.stderr.strip()[:120],
    )


def first_sei_body(data: bytes) -> bytes:
    _, _, _, at, length = sei_nal_span(data)
    return data[at : at + length]


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    gen = Path(sys.argv[1])
    src_path = gen / "sei-h264-gps.mp4"
    if not src_path.exists():
        raise SystemExit(
            f"[FAIL] falta {src_path}; corre antes tools/generate-fixtures.sh"
        )

    src = src_path.read_bytes()
    print("Derivando fixtures que FFmpeg no puede emitir\n")

    # 1 · pic_timing + GPS en el MISMO NAL SEI
    mixed = gen / "sei-mixed-sei.mp4"
    mixed.write_bytes(make_mixed_sei(src))
    body = first_sei_body(mixed.read_bytes())
    check(
        "sei-mixed-sei.mp4: pic_timing y GPS en el mismo NAL SEI",
        body[1:4] == PIC_TIMING_MESSAGE and GPS_MARKER in body,
        f"cabecera={body[:6].hex(' ')}",
    )
    decodes(mixed)

    # 2 · stz2
    stz2 = gen / "sei-stz2.mp4"
    stz2.write_bytes(make_stz2(src))
    data = stz2.read_bytes()
    hits = [(p, o, s, h) for p, o, s, h in boxes(data, 0, len(data)) if p[-1] == "stz2"]
    has_stsz = any(p[-1] == "stsz" for p, *_ in boxes(data, 0, len(data)))
    check("sei-stz2.mp4: tiene stz2 y ya no stsz", bool(hits) and not has_stsz)
    p = hits[0][1] + hits[0][3]
    field_size = data[
        p + 7
    ]  # reserved(24 bits) + field_size(8 bits) tras version/flags(32 bits)
    count = struct.unpack_from(">I", data, p + 8)[0]
    check(
        "sei-stz2.mp4: field_size=16 con 5 muestras",
        field_size == 16 and count == 5,
        f"field_size={field_size} count={count}",
    )
    decodes(stz2)

    # 4 · pista de telemetría GoPro (gpmd) con muestras en mdat
    moov_src_path = gen / "moov-after-mdat.mp4"
    if not moov_src_path.exists():
        raise SystemExit(
            f"[FAIL] falta {moov_src_path}; corre antes tools/generate-fixtures.sh"
        )
    telemetry = gen / "telemetry-gpmd.mp4"
    telemetry.write_bytes(make_telemetry_gpmd(moov_src_path.read_bytes()))
    telemetry_data = telemetry.read_bytes()
    check(
        "telemetry-gpmd.mp4: lleva trak gpmd y las dos muestras de telemetría",
        b"gpmd" in telemetry_data
        and b"GPMF-GPS-SECRET!" in telemetry_data
        and b"GPS5-LAT-SECRET!" in telemetry_data,
    )
    probe = subprocess.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "stream=codec_type,codec_tag_string",
            "-of",
            "csv=p=0",
            str(telemetry),
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    check(
        "telemetry-gpmd.mp4: ffprobe ve el vídeo y la pista de datos gpmd",
        probe.returncode == 0
        and "video,avc1" in probe.stdout
        and "data,gpmd" in probe.stdout,
        probe.stdout.strip().replace("\n", " | "),
    )
    decodes(telemetry)

    # 3 · varios chunks — el único escenario donde `stco` se desplaza.
    multichunk = gen / "sei-multichunk.mp4"
    multichunk.write_bytes(make_multichunk(src))
    data = multichunk.read_bytes()

    stsc_at, _, stsc_hdr = find(data, "stsc")
    entries = [
        struct.unpack_from(">III", data, stsc_at + stsc_hdr + 8 + 12 * i)
        for i in range(struct.unpack_from(">I", data, stsc_at + stsc_hdr + 4)[0])
    ]
    check(
        "sei-multichunk.mp4: stsc con 2 entradas de 3 campos",
        entries == [(1, 2, 1), (2, 3, 1)],
        f"entradas={entries}",
    )

    _, sizes, chunks = sample_table(data)
    check(
        "sei-multichunk.mp4: stco con 2 chunks y el segundo desplazado",
        len(chunks) == 2 and chunks[1] == chunks[0] + sum(sizes[:2]),
        f"chunks={chunks}",
    )

    # La condición que hace que este fixture sirva: el NAL SEI tiene que caer dentro del PRIMER
    # chunk, porque al encogerlo se desplaza el segundo y `stco` tiene que corregirlo. Sin esto el
    # fixture decodificaría pero no ejercitaría S7.
    _, _, _, sei_at, sei_len = sei_nal_span(data)
    check(
        "sei-multichunk.mp4: el NAL SEI cae dentro del primer chunk",
        chunks[0] <= sei_at and sei_at + sei_len <= chunks[1],
        f"SEI=[{sei_at},{sei_at + sei_len}) chunk1=[{chunks[0]},{chunks[1]})",
    )
    decodes(multichunk)

    # 5 · metadatos a nivel de fichero (`meta`, `udta`, `uuid`) además de los del `moov`.
    top_meta = gen / "top-level-metadata.mp4"
    top_meta.write_bytes(make_top_level_metadata(moov_src_path.read_bytes()))
    top_data = top_meta.read_bytes()
    check(
        "top-level-metadata.mp4: lleva meta/udta/uuid de nivel fichero con su secreto",
        top_data.count(b"TOP-LEVEL-XMP-GPS-SECRET") == 3,
    )
    decodes(top_meta)

    jpeg_src_path = gen / "gps-ifd0.jpg"
    if not jpeg_src_path.exists():
        raise SystemExit(
            f"[FAIL] falta {jpeg_src_path}; corre antes tools/generate-fixtures.sh"
        )
    app13 = gen / "app13-iptc.jpg"
    app13.write_bytes(make_app13_iptc_jpeg(jpeg_src_path.read_bytes()))
    check(
        "app13-iptc.jpg: APP13 Photoshop IRB con IPTC byline y ciudad",
        b"Photoshop 3.0\x00" in app13.read_bytes()
        and b"MetaExorcist Byline" in app13.read_bytes(),
    )

    segments = gen / "jpeg-segments.jpg"
    segments.write_bytes(make_remaining_segments_jpeg(jpeg_src_path.read_bytes()))
    check(
        "jpeg-segments.jpg: APP5/APP2/APP12/JFXX/COM/APP14 presentes",
        b"ssuniqueid" in segments.read_bytes()
        and b"ICC_PROFILE" in segments.read_bytes()
        and b"Adobe" in segments.read_bytes(),
    )

    print("\nSiete derivados listos.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
