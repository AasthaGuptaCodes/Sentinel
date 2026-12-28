"""Measure the distance-based replay against hand-labelled simulated trips."""

from .journey import Settings
from .replay import SCENARIOS, Scenario, replay


CASES = {
    "demo trip": (SCENARIOS["Demo trip"], {
        "off_route": (96, 165), "stop": (195, 390), "gap": (400, 425),
    }),
    "ordinary alternate": (Scenario((
        (0, (0, 100)), (40, (200, 100)), (60, (300, 240)),
        (110, (600, 240)), (130, (720, 100)), (160, (900, 100)),
    )), {}),
    "short pause": (Scenario((
        (0, (0, 100)), (30, (200, 100)), (60, (200, 100)), (150, (900, 100)),
    )), {}),
}


def evaluate(settings: Settings) -> tuple[int, int, float, dict[str, int]]:
    false_starts = misses = duration = 0
    latency = {}
    for name, (scenario, expected) in CASES.items():
        duration += scenario.end_s
        unmatched = dict(expected)
        for frame in replay(scenario, settings):
            for event in frame.events:
                window = unmatched.get(event.kind)
                if window is None or not window[0] <= event.time_s <= window[1]:
                    false_starts += 1
                else:
                    unmatched.pop(event.kind)
                    latency[f"{name} / {event.kind}"] = event.time_s - window[0]
        misses += len(unmatched)
    return false_starts, misses, duration / 3600, latency


def main():
    false_starts, misses, hours, latency = evaluate(Settings())
    print(f"Simulated journey-hours: {hours:.2f}")
    print(f"Unexpected starts: {false_starts} ({false_starts / hours:.2f}/hour)")
    print(f"Missed labelled events: {misses}")
    for event, seconds in latency.items():
        print(f"{event}: {seconds} seconds after labelled onset")


if __name__ == "__main__":
    main()
