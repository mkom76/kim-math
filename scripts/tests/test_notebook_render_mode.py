"""Exercise rendering mode activation with no server, Docker, database or API calls."""
import ast
import contextlib
import io
import json
import pathlib
import unittest
from unittest.mock import Mock

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = (ROOT / 'scripts/notebook-production-ops.sh').read_text(encoding='utf-8').split("python3 - <<'PY'\n", 1)[1].rsplit('\nPY', 1)[0]
TREE = ast.parse(SOURCE)
FUNCTIONS = [node for node in TREE.body if isinstance(node, ast.FunctionDef) and node.name in {'render_mode_pins', 'switch_render_mode', 'verify_ready'}]

class RenderModeTests(unittest.TestCase):
    def setUp(self):
        self.expected = 'a' * 40
        self.env = {
            'SOLUTION_NOTEBOOK_ENABLED': 'true', 'SOLUTION_NOTEBOOK_DAILY_LIMIT': '3',
            'SOLUTION_NOTEBOOK_GLOBAL_DAILY_LIMIT': '20', 'SOLUTION_NOTEBOOK_GLOBAL_MONTHLY_LIMIT': '200',
            'SOLUTION_NOTEBOOK_REFERENCE_DIR': '/run/notebook-references',
            'SOLUTION_NOTEBOOK_USAGE_DIR': '/var/lib/kim-math/notebook-usage',
            'SPRING_PROFILES_ACTIVE': 'prod', 'OPENAI_API_KEY': 'private-test-value',
            'SOLUTION_NOTEBOOK_RENDER_MODE': 'server-image',
        }
        self.commands = []
        def run(args):
            self.commands.append(args)
            if args[:2] == ['docker', 'inspect']:
                return json.dumps([key + '=' + value for key, value in self.env.items()])
            return ''
        def settings(values): self.env.update(values)
        self.scope = dict(json=json, PINS=[('old.png', 'old')], STYLE_PINS=[('style.png', 'style')],
            COMPOSE=['docker-compose', '-f', 'reviewed-compose.yml'], run=run,
            inspect=Mock(return_value=self.expected), settings=Mock(side_effect=settings),
            verify_files=Mock(), wait_healthy=Mock())
        exec(compile(ast.Module(body=FUNCTIONS, type_ignores=[]), 'render-mode-check', 'exec'), self.scope)

    def test_code_mode_needs_no_external_handwriting_reference(self):
        self.assertEqual(self.scope['render_mode_pins']('code-handwriting'), [])
        self.assertEqual(self.scope['render_mode_pins']('server-image'), [('style.png', 'style')])
        with self.assertRaises(RuntimeError): self.scope['render_mode_pins']('unknown')

    def test_code_mode_readiness_checks_keep_limits_and_never_print_the_key(self):
        self.env['SOLUTION_NOTEBOOK_RENDER_MODE'] = 'code-handwriting'
        output = io.StringIO()
        with contextlib.redirect_stdout(output): self.scope['verify_ready'](self.expected)
        self.assertIn('notebook_render_mode=code-handwriting', output.getvalue())
        self.assertIn('private_references_verified=0', output.getvalue())
        self.assertNotIn('private-test-value', output.getvalue())
        self.scope['verify_files'].assert_called_once_with([])
        self.assertFalse(any('sha256sum' in command for command in self.commands))

    def test_activation_recreates_only_backend_and_changes_only_render_mode(self):
        self.scope['verify_ready'] = Mock()
        with contextlib.redirect_stdout(io.StringIO()): self.scope['switch_render_mode'](self.expected, 'code-handwriting')
        self.scope['settings'].assert_called_once_with({'SOLUTION_NOTEBOOK_RENDER_MODE': 'code-handwriting'})
        self.assertEqual(self.commands[-1], self.scope['COMPOSE'] + ['up', '-d', '--no-deps', 'backend'])
        self.scope['verify_ready'].assert_called_once_with(self.expected)

    def test_failed_readiness_restores_and_checks_the_previous_mode(self):
        self.scope['verify_ready'] = Mock(side_effect=[RuntimeError('not ready'), None])
        with contextlib.redirect_stdout(io.StringIO()), self.assertRaisesRegex(RuntimeError, 'not ready'):
            self.scope['switch_render_mode'](self.expected, 'code-handwriting')
        self.assertEqual([call.args[0] for call in self.scope['settings'].call_args_list], [
            {'SOLUTION_NOTEBOOK_RENDER_MODE': 'code-handwriting'}, {'SOLUTION_NOTEBOOK_RENDER_MODE': 'server-image'}])
        self.assertEqual(self.scope['wait_healthy'].call_count, 2)
        self.assertEqual(self.env['SOLUTION_NOTEBOOK_RENDER_MODE'], 'server-image')

    def test_changed_revision_or_unknown_mode_is_rejected_before_any_setting_change(self):
        self.scope['inspect'].return_value = 'b' * 40
        with self.assertRaisesRegex(RuntimeError, 'Expected code'): self.scope['switch_render_mode'](self.expected, 'code-handwriting')
        self.scope['inspect'].return_value = self.expected
        self.env['SOLUTION_NOTEBOOK_RENDER_MODE'] = 'unknown'
        with self.assertRaisesRegex(RuntimeError, 'Unknown'): self.scope['switch_render_mode'](self.expected, 'code-handwriting')
        self.scope['settings'].assert_not_called()

if __name__ == '__main__': unittest.main()
