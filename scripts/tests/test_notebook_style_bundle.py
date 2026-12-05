"""Validate private style transfer without contacting GitHub, Docker, a server, or OpenAI."""
import ast, base64, hashlib, io, os, pathlib, re, shutil, stat, subprocess, tempfile, unittest, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = (ROOT/'scripts/notebook-production-ops.sh').read_text(encoding='utf-8').split("python3 - <<'PY'\n",1)[1].rsplit('\nPY',1)[0]
TREE = ast.parse(SOURCE)
FUNCTIONS = [node for node in TREE.body if isinstance(node,ast.FunctionDef) and node.name in {
    'decode_style_bundle','style_transfer_directory','stage_style_transfer','read_style_transfer','clear_style_transfer','atomic'}]
SCOPE = dict(base64=base64,hashlib=hashlib,io=io,os=os,re=re,stat=stat,tempfile=tempfile,zipfile=zipfile)
exec(compile(ast.Module(body=FUNCTIONS,type_ignores=[]),'style-validator','exec'),SCOPE)

class StyleBundleFixture:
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

class StyleBundleTests(StyleBundleFixture, unittest.TestCase):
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

class StyleTransferTests(StyleBundleFixture, unittest.TestCase):
    revision='a'*40
    def stage(self,root,part,payload):SCOPE['stage_style_transfer'](root,self.revision,part,payload)
    def read(self,root):return SCOPE['read_style_transfer'](root,self.revision)
    def clear(self,root):SCOPE['clear_style_transfer'](root,self.revision)
    def test_large_bundle_round_trip_and_cleanup_without_pixel_changes(self):
        self.files={name:os.urandom(40000) for name in self.files}
        self.pins=[(name,hashlib.sha256(data).hexdigest()) for name,data in self.files.items()]
        payload=self.bundle()
        self.assertGreater(len(payload),131072)
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp)
            self.stage(root,'a',payload[:90000]);self.stage(root,'b',payload[90000:])
            self.assertEqual(self.decode(self.read(root)),self.files)
            self.clear(root)
            self.assertEqual(list(root.iterdir()),[])
    def test_interrupted_transfer_can_be_removed_without_a_second_part(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp);self.stage(root,'a','AAAA')
            with self.assertRaises(RuntimeError):self.read(root)
            self.clear(root);self.clear(root)
            self.assertEqual(list(root.iterdir()),[])
    def test_revision_mismatch_and_changed_parts_preserve_existing_evidence(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp);self.stage(root,'a','AAAA')
            with self.assertRaisesRegex(RuntimeError,'revision mismatch'):
                SCOPE['clear_style_transfer'](root,'b'*40)
            with self.assertRaisesRegex(RuntimeError,'already differs'):self.stage(root,'a','BBBB')
            self.assertEqual((root/'.notebook-style-transfer/part-a').read_text(),'AAAA')
            self.clear(root)
    def test_oversized_malformed_and_unknown_parts_never_create_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp)
            for part,payload in [('a','A'*90001),('a','A\n'),('../escape','AAAA'),('b','')]:
                with self.assertRaises(RuntimeError):self.stage(root,part,payload)
            self.assertEqual(list(root.iterdir()),[])
    def test_unexpected_files_are_not_deleted_by_cleanup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp);self.stage(root,'a','AAAA')
            keep=root/'.notebook-style-transfer/unexpected';keep.write_text('keep')
            with self.assertRaises(RuntimeError):self.clear(root)
            self.assertEqual(keep.read_text(),'keep')
    def test_symlink_cannot_read_or_delete_an_outside_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=pathlib.Path(tmp);self.stage(root,'a','AAAA')
            outside=root/'outside';outside.write_text('keep')
            try:(root/'.notebook-style-transfer/part-b').symlink_to(outside)
            except OSError:self.skipTest('Symlink creation unavailable on this host')
            with self.assertRaises(RuntimeError):self.read(root)
            with self.assertRaises(RuntimeError):self.clear(root)
            self.assertEqual(outside.read_text(),'keep')
    def test_workflow_style_commands_fit_linux_argument_boundary(self):
        workflow=(ROOT/'.github/workflows/deploy.yml').read_text(encoding='utf-8')
        stages=re.findall(r'- name: Stage (?:first|second) private style transfer part\n(.*?)(?=      - name:)',workflow,re.S)
        self.assertEqual(len(stages),2)
        forwarded=[]
        for stage in stages:
            envs=re.search(r'envs: (.+)',stage).group(1).split(',')
            secrets=[name for name in envs if name.startswith('NOTEBOOK_REF')]
            forwarded.extend(secrets)
            self.assertLess(len(SOURCE.encode())+45000*len(secrets)+3000,131072)
        self.assertEqual(sorted(forwarded),['NOTEBOOK_REF1_A','NOTEBOOK_REF1_B','NOTEBOOK_REF2','NOTEBOOK_REF3'])
        job_env=workflow.split('  notebook-preflight:',1)[1].split('    steps:',1)[0]
        self.assertNotIn('NOTEBOOK_TRANSFER_REF',job_env)
    @unittest.skipUnless(os.name=='posix' and shutil.which('bash'),'Linux shell argument check')
    def test_linux_accepts_both_bounded_ssh_command_arguments(self):
        for payload_size in (90000,77436):
            padding='#'+'x'*(len(SOURCE.encode())+2048)+'\n'
            command="export NOTEBOOK_PART='"+'A'*payload_size+"'\n"+padding+'printf %s "${#NOTEBOOK_PART}"'
            result=subprocess.run(['bash','-c',command],check=True,text=True,capture_output=True)
            self.assertEqual(result.stdout,str(payload_size))

if __name__=='__main__':unittest.main()
