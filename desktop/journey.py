"""Journey rules for simulated readings and an explicit replay clock."""

from dataclasses import dataclass
from math import hypot

from .route_status import classify_route_reading


Point = tuple[float, float]
Route = tuple[Point, ...]


@dataclass(frozen=True)
class Settings:
    route_margin_m: int = 50
    off_route_s: int = 30
    route_recovery_s: int = 15
    stop_radius_m: int = 25
    stop_s: int = 180
    stop_accuracy_m: int = 10
    gap_s: int = 15
    reading_interval_s: int = 5

    def __post_init__(self):
        if any(type(value) is not int or value <= 0 for value in vars(self).values()):
            raise ValueError("Use positive whole numbers for the demo settings.")
        if self.gap_s <= self.reading_interval_s:
            raise ValueError("The GPS gap timeout must exceed the reading interval.")


@dataclass(frozen=True)
class Reading:
    time_s: int
    position: Point
    accuracy_m: float | None


@dataclass(frozen=True)
class Event:
    kind: str
    time_s: int
    elapsed_s: int
    distance_m: float | None = None


def distance_to_segment(point: Point, start: Point, end: Point) -> float:
    """Measure the shortest distance to the segment, including its endpoints."""
    dx, dy = end[0] - start[0], end[1] - start[1]
    px, py = point[0] - start[0], point[1] - start[1]
    length_squared = dx * dx + dy * dy
    if length_squared == 0:
        return hypot(px, py)
    fraction = max(0.0, min(1.0, (px * dx + py * dy) / length_squared))
    return hypot(px - fraction * dx, py - fraction * dy)


class JourneyEngine:
    def __init__(self, routes: tuple[Route, ...], settings: Settings):
        if not routes or any(len(route) < 2 for route in routes):
            raise ValueError("Provide routes with at least two points each.")
        self.routes = routes
        self.settings = settings
        self.status = "uncertain"
        self.last_reading: Reading | None = None
        self.away_since: int | None = None
        self.near_since: int | None = None
        self.off_route_reported = False
        self.stop_start: Reading | None = None
        self.reported_stop: Point | None = None

    @property
    def gap_deadline(self) -> int | None:
        if self.last_reading is not None and self.status != "paused":
            return self.last_reading.time_s + self.settings.gap_s
        return None

    def tick(self, time_s: int) -> Event | None:
        """Process a clock update even when no location reading arrives."""
        deadline = self.gap_deadline
        if deadline is None or time_s < deadline:
            return None

        self.status = "paused"
        self.away_since = None
        self.near_since = None
        self.stop_start = None
        return Event("gap", time_s, time_s - self.last_reading.time_s)

    def observe(self, reading: Reading) -> tuple[Event, ...]:
        self.last_reading = reading
        distance_m = min(
            distance_to_segment(reading.position, start, end)
            for route in self.routes
            for start, end in zip(route, route[1:])
        )
        self.status = classify_route_reading(
            distance_m, reading.accuracy_m, self.settings.route_margin_m
        )
        route_event = self._check_route(reading.time_s, distance_m)
        stop_event = self._check_stop(reading)
        return tuple(event for event in (route_event, stop_event) if event is not None)

    def _check_route(self, time_s: int, distance_m: float) -> Event | None:
        if self.status == "near":
            self.away_since = None
            if self.near_since is None:
                self.near_since = time_s
            if time_s - self.near_since >= self.settings.route_recovery_s:
                self.off_route_reported = False
            return None

        self.near_since = None
        if self.status == "uncertain":
            self.away_since = None
            return None

        if self.away_since is None:
            self.away_since = time_s
        elapsed_s = time_s - self.away_since
        if elapsed_s >= self.settings.off_route_s and not self.off_route_reported:
            self.off_route_reported = True
            return Event("off_route", time_s, elapsed_s, distance_m)
        return None

    def _check_stop(self, reading: Reading) -> Event | None:
        if reading.accuracy_m is None or reading.accuracy_m > self.settings.stop_accuracy_m:
            self.stop_start = None
            return None

        if self.reported_stop is not None:
            if hypot(
                reading.position[0] - self.reported_stop[0],
                reading.position[1] - self.reported_stop[1],
            ) <= self.settings.stop_radius_m:
                return None
            self.reported_stop = None
            self.stop_start = None

        if self.stop_start is None:
            self.stop_start = reading
            return None

        distance_m = hypot(
            reading.position[0] - self.stop_start.position[0],
            reading.position[1] - self.stop_start.position[1],
        )
        if distance_m > self.settings.stop_radius_m:
            self.stop_start = reading
            return None

        elapsed_s = reading.time_s - self.stop_start.time_s
        if elapsed_s >= self.settings.stop_s:
            self.reported_stop = self.stop_start.position
            return Event("stop", reading.time_s, elapsed_s, distance_m)
        return None
