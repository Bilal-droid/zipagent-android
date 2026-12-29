import zipfile, sys, os
base, dex, so, out = sys.argv[1:5]
zin = zipfile.ZipFile(base)
zout = zipfile.ZipFile(out, 'w', allowZip64=True)
def copy_entry(name, data, stored=False, mode=0o100644):
    zi = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
    zi.external_attr = (0o100000 | mode) << 16
    zi.create_system = 3
    zout.writestr(zi, data)
for info in zin.infolist():
    data = zin.read(info.filename)
    zi = zipfile.ZipInfo(info.filename, date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = info.compress_type
    zi.external_attr = info.external_attr
    zi.create_system = 3
    zout.writestr(zi, data)
with open(dex, 'rb') as f:
    copy_entry('classes.dex', f.read())
with open(so, 'rb') as f:
    copy_entry('lib/arm64-v8a/libzipagent.so', f.read(), stored=True, mode=0o755)
zout.close()
zin.close()
print('packaged', out, os.path.getsize(out))
