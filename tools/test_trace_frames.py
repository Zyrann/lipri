import unittest
from analyze_trace import frame_time_metrics, curve_metrics
from types import SimpleNamespace


class FrameTimeTest(unittest.TestCase):
    def test_small_aim_curves_are_normalized_to_real_block_interaction_packets(self):
        trace = SimpleNamespace(events=[{"t": 0, "note": "AIM to 0.200 0.000 in 0.050 s from 0.000 0.000"}],
            frames=[{"t": t, "cam_yaw": .2, "cam_pitch": 0} for t in [0,16,33]],
            packets=[{"note": name} for name in ["PlayerInteractBlockC2SPacket", "PlayerInteractItemC2SPacket", "PlayerInteractBlockC2SPacket"]])
        result = curve_metrics(trace)
        self.assertEqual(1, result["small_aim_curves_le_1deg"])
        self.assertEqual(2, result["block_interaction_packets"])
        self.assertEqual(50, result["small_aim_curves_per_100_block_interactions"])

    def test_a_single_stall_is_preserved_in_the_slowest_one_percent(self):
        result = frame_time_metrics([16.666] * 99 + [200])
        self.assertEqual(5, result["frame_1pct_low_fps"])
        self.assertEqual(200, result["frame_ms_max"])
        self.assertEqual(16.67, result["frame_ms_p50"])

    def test_the_tail_uses_the_whole_slowest_one_percent_and_rounds_up(self):
        result = frame_time_metrics([10] * 199 + [100, 200])
        self.assertAlmostEqual(1000 / ((200 + 100 + 10) / 3), result["frame_1pct_low_fps"], places=2)

    def test_startup_zero_and_invalid_timestamps_are_not_fps_samples(self):
        self.assertEqual(50, frame_time_metrics([0, -1, float("nan"), float("inf"), 20])["frame_1pct_low_fps"])
        self.assertEqual(0, frame_time_metrics([])["frame_1pct_low_fps"])


if __name__ == "__main__":
    unittest.main()
