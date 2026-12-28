# Sentinel

Sentinel is an experimental Android trip companion. It compares phone GPS readings with expected driving routes and can nudge the passenger about a sustained route change, a long stop, or missing location updates. A Python desktop demo plays back simulated journeys.

## How it works

The passenger shares a destination from Google Maps or chooses one in Sentinel, then confirms it. The FastAPI backend fetches suggested routes and returns their route lines. Once monitoring starts, the phone checks GPS against those lines and delivers nudges locally. The route check measures proximity and can be uncertain on parallel roads or during poor GPS reception. During an active trip, the passenger can also share one GPS point through a link that expires after 10 minutes and can be ended from the app.

## Repository layout

| Directory | Contents |
| --- | --- |
| [android/](android/) | Android app, notification settings, and phone test instructions |
| [backend/](backend/) | FastAPI routing and check-in endpoints, local setup, and backend tests |
| [desktop/](desktop/) | Python journey engine, simulated trips, Tkinter demo, and replay tests |
| [docs/](docs/) | [Desktop replay architecture](docs/desktop-replay.md) and [phone validation checklist](docs/phone-validation.md) |

## Run the desktop demo

Run `python -B demo.py` from the repository root with Python and Tkinter. Pick a pretend trip and click **Start replay**. You can change thresholds and switches before each replay.

To run the tests, install the backend requirements first:

```powershell
python -m pip install -r backend/requirements.txt
python -B -m unittest -v
```

See the [Android guide](android/README.md) for phone setup and the [backend guide](backend/README.md) for local setup.
