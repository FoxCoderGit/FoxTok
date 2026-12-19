"""Read class/method definitions from the pinned APK without running its code."""
import argparse, hashlib, json, pathlib, re, struct, zipfile


def inspect(apk, pattern):
    result = []
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if not re.fullmatch(r'classes\d*\.dex', name): continue
            data = archive.read(name)
            assert data.startswith(b'dex\n')
            def u32(offset): return struct.unpack_from('<I', data, offset)[0]
            def u16(offset): return struct.unpack_from('<H', data, offset)[0]
            def uleb(offset):
                value = 0
                for shift in range(0, 35, 7):
                    byte = data[offset]; offset += 1
                    value |= (byte & 127) << shift
                    if not byte & 128: return value, offset
                raise ValueError('Invalid ULEB128')
            def string(index):
                offset = u32(u32(0x3c) + index * 4)
                _, offset = uleb(offset)
                return data[offset:data.index(b'\0', offset)].decode('utf-8', errors='replace')
            def typename(index): return string(u32(u32(0x44) + index * 4))
            def method(index, flags, code):
                offset = u32(0x5c) + index * 8
                proto = u32(0x4c) + u16(offset + 2) * 12
                params = u32(proto + 8)
                arguments = [typename(u16(params + 4 + i * 2)) for i in range(u32(params))] if params else []
                return {'name': string(u32(offset + 4)), 'return': typename(u32(proto + 4)),
                        'parameters': arguments, 'flags': flags, 'hasCode': bool(code)}
            for i in range(u32(0x60)):
                offset = u32(0x64) + i * 32
                descriptor = typename(u32(offset))
                if not pattern.search(descriptor): continue
                cursor = u32(offset + 24)
                methods = []
                if cursor:
                    counts = []
                    for _ in range(4):
                        n, cursor = uleb(cursor); counts.append(n)
                    for _ in range(counts[0] + counts[1]):
                        _, cursor = uleb(cursor); _, cursor = uleb(cursor)
                    for count in counts[2:]:
                        index = 0
                        for _ in range(count):
                            delta, cursor = uleb(cursor); index += delta
                            flags, cursor = uleb(cursor); code, cursor = uleb(cursor)
                            methods.append(method(index, flags, code))
                result.append({'dex': name, 'class': descriptor, 'methods': methods})
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('apk', type=pathlib.Path)
    parser.add_argument('--pattern', required=True)
    parser.add_argument('--output', type=pathlib.Path, required=True)
    args = parser.parse_args()
    with args.apk.open('rb') as source: digest = hashlib.file_digest(source, 'sha256').hexdigest()
    classes = inspect(args.apk, re.compile(args.pattern))
    args.output.write_text(json.dumps({'sha256': digest, 'classes': classes}, indent=2), encoding='utf-8')
    print(f'{len(classes)} class definitions, {sum(len(c["methods"]) for c in classes)} defined methods; {args.output}')
