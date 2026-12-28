"""Pretend routes and deterministic playback."""

from dataclasses import dataclass
from typing import Iterator

from .journey import Event, JourneyEngine, Point, Reading, Settings


ROUTES = (
    ((0, 100), (900, 100)),
    ((0, 100), (200, 100), (300, 240), (600, 240), (720, 100), (900, 100)),
)


@dataclass(frozen=True)
class Scenario:
    waypoints: tuple[tuple[int, Point], ...]
    silent_between: tuple[int, int] | None = None
    noisy_time: int | None = None

    @property
    def end_s(self) -> int:
        return self.waypoints[-1][0]

    def readings(self, interval_s: int) -> Iterator[Reading]:
        segment = 0
        for time_s in range(0, self.end_s + 1, interval_s):
            if self.silent_between and self.silent_between[0] <= time_s < self.silent_between[1]:
                continue
            while time_s > self.waypoints[segment + 1][0]:
                segment += 1
            start_s, (start_x, start_y) = self.waypoints[segment]
            end_s, (end_x, end_y) = self.waypoints[segment + 1]
            fraction = (time_s - start_s) / (end_s - start_s)
            position = (
                start_x + fraction * (end_x - start_x),
                start_y + fraction * (end_y - start_y),
            )
            if time_s == self.noisy_time:
                yield Reading(time_s, (position[0], position[1] + 55), 20)
            else:
                yield Reading(time_s, position, 4)


SCENARIOS = {
    "Demo trip": Scenario(
        (
            (0, (0, 100)), (40, (200, 100)), (60, (300, 240)),
            (90, (420, 240)), (105, (460, 380)), (150, (600, 380)),
            (165, (600, 240)), (180, (720, 100)), (195, (770, 100)),
            (390, (770, 100)), (430, (900, 100)),
        ),
        silent_between=(400, 425),
        noisy_time=75,
    ),
    "Parallel road": Scenario(
        ((0, (0, 100)), (20, (200, 125)), (75, (750, 125)), (90, (900, 100)))
    ),
    "U-turn": Scenario(
        ((0, (0, 100)), (40, (400, 100)), (60, (200, 100)), (130, (900, 100)))
    ),
}


@dataclass(frozen=True)
class Frame:
    time_s: int
    position: Point
    status: str
    events: tuple[Event, ...] = ()


def replay(scenario: Scenario, settings: Settings) -> Iterator[Frame]:
    engine = JourneyEngine(ROUTES, settings)
    for reading in scenario.readings(settings.reading_interval_s):
        deadline = engine.gap_deadline
        if deadline is not None and deadline < reading.time_s:
            event = engine.tick(deadline)
            yield Frame(deadline, engine.last_reading.position, engine.status, (event,))

        events = engine.observe(reading)
        yield Frame(reading.time_s, reading.position, engine.status, events)

    deadline = engine.gap_deadline
    if deadline is not None and deadline <= scenario.end_s:
        event = engine.tick(deadline)
        yield Frame(deadline, engine.last_reading.position, engine.status, (event,))
