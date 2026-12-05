"""Validate private style transfer without contacting GitHub, Docker, a server, or OpenAI."""
import ast, base64, hashlib, io, pathlib, stat, unittest, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = (ROOT/'scripts/notebook-production-ops.sh').read_text(encoding='utf-8').split("python3 - <<'PY'\n",1)[1].rsplit('\nPY',1)[0]
TREE = ast.parse(SOURCE)
FUNCTION = next(node for node in TREE.body if isinstance(node,ast.FunctionDef) and node.name=='decode_style_bundle')
SCOPE = dict(base64=base64,hashlib=hashlib,io=io,stat=stat,zipfile=zipfile)
exec(compile(ast.Module(body=[FUNCTION],type_ignores=[]),'style-validator','exec'),SCOPE)

class StyleBundleTests(unittest.TestCase):
    def setUp(self):
        self.files={'one.png':b'first reference','two.png':b'second reference','three.png':b'third reference'}
        self.pins=[(name,hashlib.sha256(data).hexdigest()) for name,data in self.files.items()]
    def bundle(self,files=None,symlink=None):
        out=io.BytesIO()
        with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as z:
            for name,data in (self.files if files is None else files).items():
                if name==symlink:
                    info=zipfile.ZipInfo(name);info.create_system=3;info.external_attr=(stat.S_IFLNK|0o777)<<16
                    z.writestr(info,data)
                else:z.writestr(name,data)
        return base64.b64encode(out.getvalue()).decode()
    def decode(self,payload):return SCOPE['decode_style_bundle'](payload,self.pins)
    def test_exact_bundle_is_accepted_without_modifying_bytes(self):
        self.assertEqual(self.decode(self.bundle()),self.files)
    def test_changed_pixels_are_rejected(self):
        files=dict(self.files);files['one.png']=b'changed'
        with self.assertRaisesRegex(RuntimeError,'checksum'):self.decode(self.bundle(files))
    def test_extra_paths_and_traversal_are_rejected(self):
        for name in ['extra.png','../escape.png','/tmp/escape.png']:
            files=dict(self.files);files[name]=b'extra'
            with self.assertRaises(RuntimeError):self.decode(self.bundle(files))
    def test_missing_files_and_symlinks_are_rejected(self):
        with self.assertRaises(RuntimeError):self.decode(self.bundle({'one.png':b'first reference'}))
        with self.assertRaisesRegex(RuntimeError,'Invalid private style entry'):self.decode(self.bundle(symlink='one.png'))
    def test_invalid_and_oversized_payloads_are_rejected(self):
        for payload in ['', '!'*4, 'A'*196609]:
            with self.assertRaises((RuntimeError,ValueError)):self.decode(payload)
    def test_java_and_operational_pins_match(self):
        pins_node=next(node for node in TREE.body if isinstance(node,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='STYLE_PINS' for t in node.targets))
        pins=ast.literal_eval(pins_node.value)
        java=(ROOT/'src/main/java/com/example/service/notebook/NotebookHandwritingStyle.java').read_text(encoding='utf-8')
        import re
        self.assertEqual(pins,re.findall(r'\{"([^"]+)", "([0-9a-f]{64})"\}',java))

if __name__=='__main__':unittest.main()
