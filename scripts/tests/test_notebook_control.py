"""Startup regression tests without opening windows or starting workers."""
import importlib.util, json, os, tempfile, unittest
from pathlib import Path
from unittest.mock import MagicMock, patch
import sys
BASE=Path(__file__).resolve().parents[1]/'notebook-worker'
sys.path.insert(0,str(BASE))
# GUI is mocked: this suite also runs on headless Linux deployment runners.
with patch.dict(sys.modules, {'tkinter': MagicMock()}):
    import control

class StartupTests(unittest.TestCase):
    def run_startup(self, configured):
        with tempfile.TemporaryDirectory() as tmp:
            store=Path(tmp)/'KimMathNotebookWorker';store.mkdir()
            materials=Path(tmp)/'materials';materials.mkdir()
            if configured:
                (store/'sample.credentials.json').write_text('{}')
                (store/'settings.json').write_text(json.dumps({'materials':str(materials)}))
            class Var:
                def __init__(self,value=''):self.value=value
                def get(self):return self.value
                def set(self,value):self.value=value
            root=MagicMock(); process=MagicMock();process.poll.return_value=None
            with patch.dict(os.environ,{'LOCALAPPDATA':tmp}), patch.object(control.subprocess,'CREATE_NO_WINDOW',0,create=True), patch.object(control.tk,'Tk',return_value=root), patch.object(control.tk,'StringVar',Var), patch.object(control,'ttk'), patch.object(control.subprocess,'Popen',return_value=process) as spawn:
                control.main()
                callbacks=[call.args[1] for call in root.after.call_args_list if call.args[0]==100]
                if configured:
                    self.assertEqual(len(callbacks),1)
                    callbacks[0]();callbacks[0]()
                    self.assertEqual(spawn.call_count,1)
                    self.assertEqual(spawn.call_args.kwargs['env']['NOTEBOOK_PACKAGES_DIR'],str(materials))
                else:
                    self.assertEqual(callbacks,[])
                    spawn.assert_not_called()
    def test_configured_pc_starts_once(self):self.run_startup(True)
    def test_unconfigured_pc_waits_for_setup(self):self.run_startup(False)

if __name__=='__main__':unittest.main()
