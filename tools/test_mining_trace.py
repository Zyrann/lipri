import unittest

from mining_trace import analyze


def frame(stage, target="1:2:3", milliseconds="16.7"):
    return {"kind": "F", "crack_stage": str(stage), "crack_target": target, "frame_ms": milliseconds}


class MiningTraceTest(unittest.TestCase):
    def test_transition_swings_are_rejected_but_actual_mining_swings_are_allowed(self):
        rows = [{"kind": "K", "tick": "1", "note": "HandSwingC2SPacket | step #1 BreakAction/AIM | visible looking at 2, 3, 4 UP"},
                {"kind": "K", "tick": "2", "note": "HandSwingC2SPacket | step #1 BreakAction/MINE | visible looking at 2, 3, 4 UP"},
                {"kind": "K", "tick": "3", "note": "HandSwingC2SPacket | step #2 PlaceAction/CLICK | visible looking at 2, 3, 4 UP"}]
        report = analyze(rows)
        self.assertEqual(report["mining_swings"], 2)
        self.assertEqual([swing["tick"] for swing in report["premature_swings"]], ["1"])

    def test_real_trace_decimal_stages_and_fast_singleplayer_gaps(self):
        rows = [frame("0.0"), frame("2.0"), frame("6.0"), frame("9.0")]
        rows.insert(2, {"kind": "T", "crack_stage": "8.0"})
        report = analyze(rows)
        self.assertEqual(report["episodes"], 1)
        self.assertEqual(report["mining_frames"], 4)
        self.assertEqual(report["break_stages"], [{"target": "1:2:3", "stages": [0, 2, 6, 9]}])
        self.assertEqual(report["progression_failures"], [])
        self.assertEqual(report["all_ten_stages"], 0)

    def test_same_block_mined_again_is_a_separate_episode(self):
        rows = [frame(0), frame(9), frame(-1), frame(0), frame(9)]
        report = analyze(rows)
        self.assertEqual(report["episodes"], 2)
        self.assertEqual(report["progression_failures"], [])

    def test_popping_final_texture_and_backwards_cracks_are_reported(self):
        report = analyze([frame(9), frame(0, "4:5:6"), frame(8, "4:5:6"),
                          frame(4, "4:5:6"), frame(9, "4:5:6")])
        self.assertEqual(len(report["progression_failures"]), 2)

    def test_stalls_are_measured_only_while_cracks_are_rendered(self):
        report = analyze([frame(-1, milliseconds="1200"), frame(0), frame(9, milliseconds="401.8")])
        self.assertEqual(report["longest_mining_frame_ms"], 401.8)
        self.assertEqual(report["mining_frames_over_100_ms"], 1)


if __name__ == "__main__":
    unittest.main()
