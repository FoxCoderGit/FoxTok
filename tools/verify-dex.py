"""Check the *compiled* runtime namespace, including R8 API outlines/synthetic helpers."""
import pathlib,zipfile,struct,json,sys

def classes(apk):
    result=[]
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if not (name.startswith('classes') and name.endswith('.dex')):continue
            data=z.read(name);assert data[:4]==b'dex\n'
            def u32(offset):return struct.unpack_from('<I',data,offset)[0]
            strings=u32(0x3c);types=u32(0x44)
            def descriptor(type_index):
                string_index=u32(types+type_index*4);offset=u32(strings+string_index*4)
                while data[offset]&0x80:offset+=1
                offset+=1
                return data[offset:data.index(b'\0',offset)].decode('utf-8')
            for index in range(u32(0x60)):
                result.append(descriptor(u32(u32(0x64)+index*32)))
    assert result
    return result

if __name__=='__main__':
    apk=pathlib.Path(sys.argv[1]);names=classes(apk)
    if '--bootstrap' in sys.argv:
        allowed=('Ldev/foxtok/','Landroid/','Landroidx/','Lkotlin/','Lkotlinx/','Lorg/jetbrains/','Lcom/google/','Lj$/')
        bad=[n for n in names if not n.startswith(allowed)]
    else:
        assert 'Ldev/foxtok/runtime/WindowRuntimeImpl;' in names, 'Missing runtime entry point'
        bad=[n for n in names if not n.startswith('Ldev/foxtok/runtime/')]
    assert not bad,{'classesOutsideOwnedNamespace':bad}
    print(json.dumps({'apk':apk.name,'definedClasses':len(names),'runtimeClasses':[n for n in names if n.startswith('Ldev/foxtok/runtime/')]},indent=2))
