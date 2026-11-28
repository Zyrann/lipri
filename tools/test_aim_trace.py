import unittest
from aim_trace import analyze


def row(kind, note):
    return {"kind": kind, "note": note, "tick": "1"}


class AimTraceTest(unittest.TestCase):
    def test_each_real_interaction_gets_one_final_correction(self):
        result = analyze([row("E", "AIM_CORRECTION_LIMIT 1"),
            row("E", "AIM_FINAL_CORRECTION step #1 at 1, 2, 3: .2 degrees, correction 1"),
            row("K", "PlayerInteractBlockC2SPacket MAIN_HAND"),
            row("E", "AIM_FINAL_CORRECTION step #1 at 1, 2, 3: .1 degrees, correction 1"),
            row("K", "PlayerInteractBlockC2SPacket MAIN_HAND")])
        self.assertEqual([], result["over_limit_attempts"])
        self.assertEqual(2, result["corrected_interactions"])
        self.assertEqual(1, result["max_corrections_in_attempt"])

    def test_repeated_events_fail_even_if_the_action_counter_claims_one(self):
        correction = row("E", "AIM_FINAL_CORRECTION step #1 at 1, 2, 3: .1 degrees, correction 1")
        result = analyze([row("E", "AIM_CORRECTION_LIMIT 1"), correction, correction,
            row("K", "PlayerInteractBlockC2SPacket MAIN_HAND")])
        self.assertEqual(1, len(result["over_limit_attempts"]))
        self.assertEqual(2, result["max_corrections_in_attempt"])

    def test_a_cancelled_attempt_is_reported_separately_from_the_next_click(self):
        correction = row("E", "AIM_FINAL_CORRECTION step #1 at 1, 2, 3: .1 degrees, correction 1")
        result = analyze([row("E", "AIM_CORRECTION_LIMIT 1"), correction,
            row("T", "replanning | -"), correction, row("K", "PlayerInteractBlockC2SPacket MAIN_HAND")])
        self.assertEqual(1, result["cancelled_corrected_attempts"])
        self.assertEqual([], result["over_limit_attempts"])
        self.assertEqual(1, result["corrected_interactions"])

    def test_old_traces_cannot_prove_that_the_guard_was_active(self):
        self.assertIsNone(analyze([row("K", "PlayerInteractBlockC2SPacket MAIN_HAND")])["guard_limit"])


if __name__ == "__main__":
    unittest.main()
