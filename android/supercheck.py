import sys, zipfile, hashlib, json
apk=sys.argv[1]
required=[
'AndroidManifest.xml','classes.dex','assets/touchHLE_bundled/DeadSpace.ipa','assets/touchHLE_bundled/bundle.id',
'lib/arm64-v8a/libtouchHLE.so','lib/arm64-v8a/libSDL2.so',
'assets/overlay/TitleChinese.ttf','assets/overlay/StoryChinese.ttf','assets/overlay/ChapterEnglish.ttf','assets/overlay/subtitles-original.json',
'assets/touchHLE_dylibs/libsqlite3.dylib','assets/touchHLE_dylibs/libz.1.2.3.dylib',
'assets/touchHLE_fonts/NotoSansSC-Regular.otf','assets/touchHLE_fonts/NotoSansJP-Regular.otf',
'assets/touchHLE_default_options.txt']
with zipfile.ZipFile(apk) as z:
    names=z.namelist(); dup=sorted({n for n in names if names.count(n)>1})
    bad=z.testzip()
    missing=[n for n in required if n not in z.namelist()]
    forbidden_stage=[n for n in names if n.startswith('assets/touchHLE_bundled/') and n.endswith(('.r7-stage','.stage','.tmp'))]
    placeholder_runtime=[n for n in ('assets/touchHLE_dylibs','assets/touchHLE_fonts') if n in names]
    expected=z.read('assets/touchHLE_bundled/bundle.id').decode().strip().lower()
    h=hashlib.sha256()
    with z.open('assets/touchHLE_bundled/DeadSpace.ipa') as f:
        for b in iter(lambda:f.read(1024*1024),b''): h.update(b)
    actual=h.hexdigest()
    libs=[n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print(json.dumps({'apk_size':__import__('os').path.getsize(apk),'zip_entries':len(names),'duplicates':dup,'crc_bad':bad,'missing':missing,'forbidden_stage':forbidden_stage,'placeholder_runtime':placeholder_runtime,'bundle_id':expected,'ipa_sha256':actual,'ipa_matches':expected==actual,'native_libs':libs},indent=2))
    if dup or bad or missing or forbidden_stage or placeholder_runtime or expected!=actual: raise SystemExit(2)
