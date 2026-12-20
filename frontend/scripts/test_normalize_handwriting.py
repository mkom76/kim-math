"""Ink geometry regressions; fixtures are simple shapes, never font glyphs."""
import unittest, io, base64
from PIL import Image, ImageDraw
from normalize_handwriting import prepare, grow_strokes, topology, width, EM, TARGET
import numpy as np

def asset(image):
    rgba = Image.new('RGBA', image.size, (16, 22, 30, 0))
    rgba.putalpha(image)
    b = io.BytesIO()
    rgba.save(b, format='PNG')
    return {'src': 'data:image/png;base64,' + base64.b64encode(b.getvalue()).decode(), 'w': image.width, 'h': image.height, 'height': 0.84, 'baseline': 0.79, 'padX': 0, 'padY': 0, 'kind': 'hangul'}

def mask(glyph):
    return np.asarray(Image.open(io.BytesIO(base64.b64decode(glyph['src'].split(',')[1]))).convert('RGBA').getchannel('A')) > 110

class InkPreparationTest(unittest.TestCase):

    def test_different_pen_widths_converge_without_losing_the_stroke(self):
        widths = []
        for stroke in (3, 14):
            image = Image.new('L', (90, 120))
            d = ImageDraw.Draw(image)
            d.line((45, 12, 45, 108), fill=255, width=stroke)
            prepared, report = prepare('가', asset(image))
            widths.append(width(mask(prepared)) / EM)
            self.assertTrue(report['topologyPreserved'])
            self.assertEqual(topology(mask(prepared)), (1, 0))
        self.assertLess(abs(widths[0] - widths[1]), 0.008)
        for value in widths:
            self.assertAlmostEqual(value, 0.0444, delta=0.008)

    def test_speck_is_removed_but_detached_dot_bottom_stroke_and_hole_survive(self):
        image = Image.new('L', (120, 120))
        d = ImageDraw.Draw(image)
        d.ellipse((20, 28, 55, 63), outline=255, width=4)
        d.ellipse((34, 9, 40, 15), fill=255)
        d.line((80, 15, 80, 90), fill=255, width=4)
        d.line((23, 87, 60, 87), fill=255, width=4)
        d.point((1, 110), fill=255)
        prepared, report = prepare('히', asset(image))
        self.assertEqual(report['removedComponents'], 1)
        self.assertEqual(topology(mask(prepared)), (4, 1))
        self.assertTrue(report['topologyPreserved'])

    def test_prepared_assets_are_not_processed_twice(self):
        image = Image.new('L', (40, 100))
        ImageDraw.Draw(image).line((20, 8, 20, 92), fill=255, width=4)
        first, _ = prepare('가', asset(image))
        second, report = prepare('가', first)
        self.assertEqual(first, second)
        self.assertTrue(report['alreadyPrepared'])

    def test_narrow_gaps_can_gain_ink_without_merging_strokes_or_closing_counter(self):
        image = Image.new('L', (100, 120))
        draw = ImageDraw.Draw(image)
        draw.ellipse((15, 25, 40, 80), outline=255, width=1)
        draw.line((42, 20, 42, 100), fill=255, width=1)
        prepared, report = prepare('역', asset(image))
        self.assertEqual(topology(mask(prepared)), (2, 1))
        self.assertTrue(report['topologyPreserved'])
        self.assertGreater(width(mask(prepared)) / EM, 0.025)

    def test_open_counter_and_nearby_stroke_keep_their_gaps_while_gaining_ink(self):
        image = Image.new('L', (110, 125))
        draw = ImageDraw.Draw(image)
        draw.line([(80, 54), (80, 15), (15, 15), (15, 105), (80, 105), (80, 58)], fill=255, width=1)
        draw.line((85, 15, 85, 105), fill=255, width=1)
        original = np.asarray(image) > 0
        corrected = np.asarray(grow_strokes(original, TARGET)) > 110
        self.assertEqual(topology(corrected), topology(original))
        self.assertTrue(corrected[original].all())
        self.assertGreater(width(corrected) / EM, 0.035)
if __name__ == '__main__':
    unittest.main()
