# SENTINEL first demo architecture

This is the architecture for review before implementation. The agreed passenger behaviour and default settings are in [DECISIONS.md](DECISIONS.md).

## What the demo does

Replay a pretend cab trip on a simple map with two expected routes to the same destination. Show the moving cab, what we can currently tell about the trip, and a timeline of enabled nudges. The same trip can be replayed with different settings.

```text
Scenario ── routes ────────────────► Journey engine
    │                                     ▲     │
    └── GPS readings ──► Replay clock ─────┘     │ status and events
                                                ▼
Scenario ── routes ──────────────────────────► Screen
Settings ── measurement rules ───► Journey engine
Settings ── nudge switches ──────► Screen
```

## What each piece owns

| Piece | Job |
| --- | --- |
| Scenario | Defines the two routes and the trip readings. A route is an ordered list of points joined by straight lines. A reading has a time in seconds, a position in metres on the pretend map, and an optional accuracy estimate in metres. |
| Replay clock | Passes the route and a fresh copy of the selected settings to the engine at the beginning. Feeds readings in time order and advances through gaps. A reading due at the same time as a gap deadline is processed first. |
| Route geometry | Measures the shortest distance from a reading to either route by checking the line segments between points. This calculation has no timer or trip history. |
| Journey engine | Keeps the current route status, the last reading time, the stop and off-route timers, and whether each event has already been reported. Receives readings and clock ticks. Produces status and events, each event with a time and the measurements behind it. |
| Screen | Draws the routes and cab, shows the current status, and uses the switches to decide which events to show as nudges. If readings pause, it marks the last position as stale. |
| Tests | Compare the engine's output with the expected status, event count, and event time for each pretend trip. The tests can run with the replay clock by itself. |

The engine and geometry can be ordinary Python. The choice of map interface can wait until we can replay and inspect one complete trip.

## Settings and trip state

- Capture settings when the passenger starts a replay. Starting again creates a fresh engine and clears its previous events.
- Measurement settings influence what the engine detects. Nudge switches influence what the screen shows. Turning off an off-route nudge still lets the screen show **Away from expected routes**.
- The engine uses the pretend clock for every timer. Replaying the same inputs with the same settings produces the same result, regardless of replay speed.
- When location updates pause, show **Location updates paused** and clear pending stop and off-route timers. Remember which events were already reported. A fresh reading restores route checking, and the usual rules determine when another nudge can qualify.

## One trip through the pieces

1. The replay delivers readings near the alternate route. The engine reports **Near an expected route**, and the screen stays quiet.
2. At **00:45**, a reading is clearly beyond the route margin for both routes. The engine switches to **Away from expected routes** and starts the off-route timer. Accurate readings continue outside both routes.
3. At **01:15**, a reading confirms 30 seconds away. The engine reports one off-route event. The screen adds a nudge to the timeline if its switch is on.
4. The last reading arrives at **01:20**. At **01:35**, the clock reaches the gap timeout. The engine reports **Location updates paused**, and the map marks the last point as stale.
5. Replay the same inputs with the off-route switch off. The status and event timing are the same, and the off-route nudge is hidden.

## Implementation order after review

1. Measure the distance to a route and classify a single reading as near, away, or uncertain.
2. Add the replay clock and the three timed event rules. Check the expected event times with pretend trips.
3. Add the map, settings, switches, and nudge timeline. Replay the same trips to check the passenger experience.

The demo uses metre-based coordinates and simulated readings. The future phone version supplies real observations and routes obtained from the Google Routes API. It still needs a decision about how to translate real GPS coordinates into distances. A nearby route line alone cannot tell us whether a cab is on a parallel road or travelling in the wrong direction, so both cases belong in the demo tests.
