import unittest
from analyze_trace import builder_tick_metrics


class BuilderCpuTest(unittest.TestCase):
    def test_cpu_cost_is_separate_from_gc_and_scheduling_wall_time(self):
        result = builder_tick_metrics([
            {"cpu_ms": "1", "our_ms": "3"},
            {"cpu_ms": "0", "our_ms": "4"},
            {"cpu_ms": "", "our_ms": "100"},
        ])
        self.assertEqual(1, result["builder_tick_cpu_total_ms"])
        self.assertEqual(.5, result["builder_tick_cpu_mean_ms"])
        self.assertEqual(66.67, result["builder_tick_cpu_coverage_pct"])
        self.assertEqual(107, result["builder_tick_wall_total_ms"])

    def test_legacy_or_unsupported_cpu_is_missing_evidence(self):
        result = builder_tick_metrics([{"our_ms": 2}, {"cpu_ms": -1, "our_ms": 1}])
        self.assertEqual(0, result["builder_tick_cpu_samples"])
        self.assertIsNone(result["builder_tick_cpu_total_ms"])
        self.assertIsNone(result["builder_tick_cpu_mean_ms"])

    def test_zero_cpu_is_valid_but_nonfinite_timings_are_not(self):
        result = builder_tick_metrics([{"cpu_ms": value} for value in [0, "nan", "inf", -1]])
        self.assertEqual(1, result["builder_tick_cpu_samples"])
        self.assertEqual(0, result["builder_tick_cpu_total_ms"])
        self.assertEqual(0, result["builder_tick_cpu_max_ms"])


if __name__ == "__main__":
    unittest.main()
