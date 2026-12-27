# SENTINEL decision log

Add an entry when we make or revisit a design decision. Record what we chose, why, and what might make us change it.

## Day 1 — Project scope

- **Decided · Independent monitoring engine.** SENTINEL should reduce the need to keep checking a trip. It reports observable changes, such as a long stop, and tells the passenger when location updates are unavailable. Location alone cannot explain a driver's intent or establish that a trip is safe.
- **Decided · Simulated trips first.** The ten-day sprint will build and test a local, rule-based engine using pretend GPS observations. This lets us measure missed events, false nudges, and detection time with trips whose outcomes we know. Results describe the simulated cases. Live mobile tracking, databases, and ML are later work.

## Day 1 — Google Maps and routing

- **Decided · Enter the destination once, in Google Maps.** The intended flow is to share the destination with SENTINEL. We inspected examples of both sharing actions. The handoff rules and the remaining checks are below.
- **Decided · Google Routes API and phone GPS for the first mobile version.** The API supplies possible driving routes, and the phone supplies the passenger's location. The suggested routes can differ from the one Google Maps is using. Review Google's applicable terms before choosing how to use, display, or store route information. [Alternative routes](https://developers.google.com/maps/documentation/routes/alternative-routes) · [Routes API policies](https://developers.google.com/maps/documentation/routes/policies)
- **Deferred · Navigation Connect.** Revisit if access to the live Google Maps route would measurably improve notifications. It requires app verification, a tracked session started through SENTINEL, and consent. We also considered OpenStreetMap routing with phone GPS. It would give us independent route suggestions and would need a separate source of live traffic. [Navigation Connect setup](https://developers.google.com/maps/documentation/navigation/connect/setup-api) · [Launch and consent](https://developers.google.com/maps/documentation/navigation/connect/launch-navigation-app) · [OSRM routing docs](https://project-osrm.org/docs/v26.5.0/http)

## Day 1 — Google Maps share handoff

- **Decided · Accept either link.** The passenger shares one Google Maps link to SENTINEL. Recommend **Share place** because it shares the destination directly. **Share directions** is also supported.
- **Decided · Read only the destination.** Open a Google Maps short link to find its full Maps link. For a place link, use the shared place. For a directions link, use the final destination and ignore the shared starting point and any intermediate stops. The phone's current GPS position is the starting point for our route request.
- **Decided · Show the destination before requesting routes.** Use a supported Google Place ID, a full address, or destination coordinates when available. Show a readable name or address when available, and show the pin if the label is too vague. After the passenger confirms, ask the Google Routes API for possible routes. If the link cannot be opened or the destination is unclear, ask the passenger to share the place again and leave monitoring off.
- **Observed · Both link types returned useful destination information.** The example place link contained a full address. The example directions links contained a destination pin, including one with only a short label. Some links use a format outside Google's public Maps URL guide. A directions link with intermediate stops listed the final destination separately, so we could identify it. The dropped-pin attempt shared a named place page with an address and no explicit pin coordinates in the link. A follow-up from an unnamed **Dropped pin** card included latitude and longitude in the expanded link, so this example can use the shared point directly as the destination. Keep the pin confirmation step because a share can also resolve to a nearby named place. [Maps URL guide](https://developers.google.com/maps/documentation/urls/get-started) · [Routes API destination inputs](https://developers.google.com/maps/documentation/routes/specify_location)

## Day 1 — When to nudge the passenger

- **Decided · Stay quiet on ordinary alternate routes.** A longer Google-suggested route alone should not trigger a nudge. A reroute can explain the new path, so keep it as context when evaluating what happened before and after it. The simulated deviation rule is defined in the first demo design below. Arrival-delay rules are open.
- **Decided · A prolonged stop is the first gentle nudge.** Send a calm, factual message about how long the cab has barely moved. The first exercise uses elapsed time, a small distance from the start of a possible stop, and one nudge per continuous stop. Use a made-up timeline with distances in metres before introducing latitude and longitude.
- **Proposed · Give reported traffic jams more time.** Fresh traffic data for the stretch the cab is on can help explain a stop, but it cannot confirm the cause. Three minutes with unknown traffic and six minutes with a reported jam were discussed as example thresholds. Exact distances, timings, and traffic rules are open.
- **Decided · Treat missing GPS updates as uncertainty in the demo.** Missing updates do not establish a stop. When adding gap handling, clear any pending stop evidence across the gap and report that location updates paused.

## Day 1 — First demo design

- **Decided · Replay a simulated trip on a simple map.** Draw a main route and an alternate to the same destination, then show the cab as a moving dot. The demo has a settings panel, a current status, and a timeline of nudges. The routes and location readings are made up. Live Maps integration, live traffic, and phone tracking come later.
- **Decided · Keep replay, decisions, and display separate.** A scenario supplies routes and readings with a time, position, and accuracy estimate. The replay supplies readings and clock ticks to the journey engine. The engine keeps the current status and reports events. The screen draws the routes and dot, shows the status, and uses the switches to decide which events become passenger-facing nudges.
- **Decided · Apply settings when a replay starts.** Every distance, duration, and accuracy cutoff below is editable. Values must be positive, and the gap timeout must exceed the normal reading interval. The simulated interval defaults to **5 seconds** and can be changed in the demo. Each nudge has its own switch, on by default. Turning a switch off keeps its status and hides its nudge. Replaying the same trip with different settings makes the behaviour easy to compare.

| Nudge | Starting rule | When it can nudge again |
| --- | --- | --- |
| Off-route | Clear readings remain beyond **50 m** from both route lines for **30 seconds**. A near or uncertain reading breaks the countdown. | After clear readings are near an expected route for **15 seconds**. |
| Long stop | Readings with reported accuracy of **10 m or better** stay within **25 m** of the candidate stop's first reading for **3 minutes**. An unclear reading breaks the countdown. | After a good reading shows movement beyond **25 m** from the notified stop's starting point. |
| Location updates paused | The clock reaches **15 seconds** without a new reading. A reading at that exact time counts as received before checking for a gap. | After readings return and another gap occurs. |

### What the passenger sees

- **Near an expected route.** The reported distance to the nearest route plus the reported accuracy radius is at most the route margin.
- **Away from expected routes.** The reported distance minus the accuracy radius exceeds the margin. The status may appear before the off-route nudge qualifies.
- **Route uncertain.** The estimated position overlaps the margin, or the reading has no accuracy estimate. A route match describes proximity to a line and cannot establish the road or direction of travel.
- **Location updates paused.** This replaces the route status while readings are missing. A gap clears pending timers and preserves the record of nudges already sent. A returning reading starts any new timing from fresh evidence.

### How we will check it

- Replay both known routes, a brief GPS wobble, a sustained detour, a short pause, a long stop, and a GPS gap during a pending event. Check the expected status, whether a nudge appears, and its timing.
- Replay the same trip with a switch off and with a different threshold. Verify the switch hides the nudge while preserving status, and the threshold changes when or whether the nudge appears.
- Keep the original routes for the entire replay. Include a parallel road and a U-turn to demonstrate what proximity alone can miss. Direction of travel, live rerouting, traffic-aware waiting, and locked-screen notification delivery are later checks.

## First Android handoff test

- **Decided · Receive one shared Google Maps link.** Android lists SENTINEL as a destination for shared text. The test screen opens a Maps short link, reads the final destination, and shows the address, name, or coordinates. The passenger can open the destination in Maps to inspect it before confirming.
- **Decided · Ask for the phone's location after confirmation.** Request location access while the app is open and read one current position. Show the coordinates, reported accuracy, and whether permission is approximate. If the passenger declines, location is disabled, or no fresh reading arrives, show a message and allow a retry.
- **Decided · Verify the handoff before requesting routes.** Test a named place, directions with stops, and an unnamed pin on an Android phone. Also test an unreadable link, permission denial, approximate location, and a missing fix. This screen does not start monitoring, make a Routes API request, or store location history.

## Android route and notification test

- **Observed · Handoff worked on the phone.** The passenger shared a Google Maps link, saw the correct destination, and received a phone location after confirming.
- **Decided · Request routes on demand in the debug build.** After a current location reading, Get driving routes sends that position and the confirmed destination to the Google Routes API. Show the suggested drive and any alternatives Google returns, with distance and estimated time. Enter a Maps Demo Key for each request. Keep it in memory for that request and leave it out of the APK and logs. A distributed version needs a separate server-side key plan.
- **Decided · Test Android notification delivery separately.** Send one clearly labelled test notification when the passenger taps the button. Ask for notification permission if Android requires it. Live background tracking and automatic nudges are later work. The existing simulated nudges remain available in the desktop replay.

## Android locked-screen off-route test

- **Observed · Routes and test notifications worked on the phone.** The passenger received route results and saw the manually requested test notification.
- **Decided · Prove automatic notification delivery with a pretend route first.** The passenger starts the test while SENTINEL is visible, then locks the phone. The test begins near a simulated alternate route. After 10 seconds, readings move away from both routes. With clear readings for 30 seconds, SENTINEL sends one nudge labelled as a test. The run ends after 55 seconds, or earlier if the passenger taps Stop test on the ongoing notification.
- **Decided · Keep the test independent of live GPS and Google.** Use a short foreground service and a bounded wake lock for the replay. No route request, API key, or location permission is needed. The phone test checks notification delivery with the screen locked. Live GPS delivery and automatic nudges on real trips are separate checks.
- **Decided · Add a FastAPI routing backend after the locked-screen test works.** Keep the Routes key on the server. The phone requests routes at trip start and checks subsequent location readings locally.

## FastAPI routing backend

- **Observed · Locked-screen replay passed on the phone.** The pretend detour produced one automatic nudge, and the Stop test action ended the trial.
- **Decided · Keep the Google key on the PC for the first backend test.** Configure it once in the local, Git-ignored backend settings. Run FastAPI on PC loopback and connect the debug APK through USB using ADB reverse. Pair the phone once with a separate code saved in the app's private settings. A hosted version will need HTTPS and its own authentication setup.
- **Decided · Make one route request when the passenger asks for routes.** FastAPI accepts the current origin and confirmed destination, requests direct driving routes with alternatives, and returns each route's type, distance, estimated time, and encoded line. Google can return one default plus up to three alternatives. Keep coordinates out of URLs and do not store trip history.
- **Decided · Keep nudge preferences on the phone.** The eventual monitoring screen applies saved preferences at the start of each trip. The routing endpoint does not receive nudge switches, thresholds, or ongoing GPS readings. This milestone connects route lookup alone.

## Live Android route monitoring

- **Observed · FastAPI routing worked on the phone.** Two destinations returned routes over USB without another Google key or pairing prompt.
- **Decided · Fetch routes before starting, then check the trip locally.** Decode the returned route lines and hold the fixed set in memory for the active trip. No ongoing GPS reading goes to FastAPI. A started trip can continue after USB is unplugged or the PC is turned off. The PC is still needed for a new lookup until the backend is hosted.
- **Decided · Start and stop live monitoring explicitly.** Start the Android location foreground service while SENTINEL is open. Require precise location and the monitoring notification. Show route status and the number of accepted readings, and provide Stop monitoring in the screen and ongoing notification. Android can stop the service. Reopening the app starts in the off state if the service was ended, and the app does not resume a trip itself.
- **Decided · Reuse the off-route and GPS-gap rules.** Compare each fresh reading with every route line using an approximate local distance in metres and its reported accuracy. Ignore duplicate, stale, and pre-trip readings. Uncertainty or a GPS gap resets pending timing. An off-route nudge can repeat only after sustained recovery near a route. Show location updates paused while a gap is active. A suspended phone can delay the gap check until the service runs again.
- **Decided · Save live preferences on the phone.** Enable or disable off-route and missing-GPS nudges independently. Save the route margin, off-route wait, recovery wait, and gap timeout. Snapshot those settings on Start monitoring. Use the demo defaults initially and verify the actual cadence on the phone.
- **Deferred · Live long-stop detection, route-direction checks, and hosting.** The locked-screen pretend test remains available. Verify continuous Android GPS with the screen locked and USB disconnected before treating the live feature as confirmed.
