"""Regression tests for the agreed replay rules."""

from dataclasses import replace
import unittest

from .journey import JourneyEngine, Reading, Settings, distance_to_segment
from .replay import ROUTES, SCENARIOS, Scenario, replay


class ReplayTests(unittest.TestCase):
    def test_geometry_uses_segments_and_clamps_to_endpoints(self):
        self.assertEqual(distance_to_segment((50, 5), (0, 0), (100, 0)), 5)
        self.assertEqual(distance_to_segment((103, 4), (0, 0), (100, 0)), 5)
        self.assertEqual(distance_to_segment((3, 4), (0, 0), (0, 0)), 5)

    def test_demo_status_and_event_timeline(self):
        frames = list(replay(SCENARIOS["Demo trip"], Settings()))
        statuses = {frame.time_s: frame.status for frame in frames}
        events = [(event.kind, event.time_s) for frame in frames for event in frame.events]
        self.assertEqual(statuses[60], "near")
        self.assertEqual(statuses[75], "uncertain")
        self.assertEqual(statuses[100], "away")
        self.assertEqual(statuses[410], "paused")
        self.assertEqual(statuses[425], "near")
        self.assertEqual(events, [("off_route", 130), ("stop", 370), ("gap", 410)])

    def test_reading_at_gap_deadline_takes_precedence(self):
        scenario = Scenario(((0, (0, 100)), (35, (350, 100))), silent_between=(5, 15))
        frames = list(replay(scenario, Settings()))
        self.assertEqual(frames[1].time_s, 15)
        self.assertTrue(all(frame.status == "near" and not frame.events for frame in frames))

    def test_a_gap_breaks_stop_timer_but_does_not_rearm_reported_stop(self):
        settings = replace(Settings(), stop_s=20, gap_s=10)
        engine = JourneyEngine(ROUTES, settings)
        for time_s in (0, 5, 10):
            self.assertFalse(engine.observe(Reading(time_s, (200, 100), 4)))
        self.assertEqual(engine.tick(20).kind, "gap")
        for time_s in (25, 30, 35, 40):
            self.assertFalse(engine.observe(Reading(time_s, (200, 100), 4)))
        self.assertEqual(engine.observe(Reading(45, (200, 100), 4))[0].kind, "stop")
        self.assertEqual(engine.tick(55).kind, "gap")
        for time_s in range(60, 95, 5):
            self.assertFalse(engine.observe(Reading(time_s, (200, 100), 4)))

    def test_off_route_rearms_after_sustained_return(self):
        engine = JourneyEngine(ROUTES, replace(Settings(), off_route_s=10))
        events = []
        for time_s, y in enumerate([400, 400, 400, 100, 100, 400, 400, 400,
                                    100, 100, 100, 100, 400, 400, 400]):
            events.extend(engine.observe(Reading(time_s * 5, (50, y), 4)))
        self.assertEqual([(event.kind, event.time_s) for event in events],
                         [("off_route", 10), ("off_route", 70)])

    def test_longer_wait_suppresses_demo_detour_event(self):
        frames = replay(SCENARIOS["Demo trip"], replace(Settings(), off_route_s=90))
        self.assertTrue(all(event.kind != "off_route" for frame in frames for event in frame.events))

    def test_parallel_road_and_turnaround_show_proximity_limit(self):
        for name in ("Parallel road", "U-turn"):
            with self.subTest(name=name):
                frames = replay(SCENARIOS[name], Settings())
                self.assertTrue(all(frame.status == "near" and not frame.events for frame in frames))


if __name__ == "__main__":
    unittest.main()
