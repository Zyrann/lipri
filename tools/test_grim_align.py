"""Regression checks for the diagnostic evidence, independent of a live game."""
import datetime
import tempfile
import unittest
from pathlib import Path

import grim_align


class GrimAlignmentTest(unittest.TestCase):
    def test_console_and_paper_log_formats_parse_the_same_prediction(self):
        for prefix in ('[12:30:01 INFO]: ', '[12:30:01] [Netty Server IO #1/INFO]: '):
            with self.subTest(prefix=prefix), tempfile.TemporaryDirectory() as folder:
                path = Path(folder) / 'server.log'
                path.write_text(''.join(prefix + line + '\n' for line in (
                    'P: 0.1 0.42 -0.2', 'A: 0.1 0.42 -0.2', 't→0.03→f O: 0.0073')), encoding='utf-8')
                predictions = grim_align.read_grim(path)
                self.assertEqual(1, len(predictions))
                self.assertEqual((0.1, 0.42, -0.2), predictions[0]['A'])
                self.assertEqual('12:30:01', predictions[0]['time'])

    def rows(self, clock='12:30:01'):
        now = datetime.datetime.now().replace(hour=int(clock[:2]), minute=int(clock[3:5]), second=int(clock[6:]), microsecond=100000)
        epoch = str(int(now.timestamp() * 1000))
        col = {'kind': 0, 'x': 1, 'y': 2, 'z': 3, 'epoch_ms': 4}
        return [['S', '10.000000000', '20.000000000', '30.000000000', epoch],
                ['S', '10.100000000', '20.420000000', '29.800000000', epoch]], col

    def test_vertical_disagreement_cannot_match_even_with_identical_horizontal_motion(self):
        rows, col = self.rows()
        grim = [{'time': '12:30:01', 'A': (0.1, -0.08, -0.2)}]
        self.assertEqual({}, grim_align.align(rows, col, grim_align.packets(rows, col), grim))

    def test_first_position_delta_is_unknown_and_does_not_match_zero(self):
        rows, col = self.rows()
        grim = [{'time': '12:30:01', 'A': (0, 0, 0)}]
        self.assertEqual({}, grim_align.align(rows, col, grim_align.packets(rows, col), grim))

    def test_startup_predictions_before_the_trace_do_not_shift_the_build_match(self):
        rows, col = self.rows()
        grim = [{'time': '12:29:00', 'A': (0, 0, 0)}] * 20
        grim.append({'time': '12:30:01', 'A': (0.1, 0.42, -0.2)})
        self.assertEqual({20: 1}, grim_align.align(rows, col, grim_align.packets(rows, col), grim))

    def test_time_anchor_handles_midnight(self):
        rows, col = self.rows('00:00:00')
        grim = [{'time': '23:59:59', 'A': (0.1, 0.42, -0.2)}]
        self.assertEqual({0: 1}, grim_align.align(rows, col, grim_align.packets(rows, col), grim))


if __name__ == '__main__':
    unittest.main()
