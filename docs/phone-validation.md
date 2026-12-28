# Sentinel phone validation

Use a stationary outdoor spot, a familiar public pedestrian path, and an ordinary trip you were already taking. Keep the PC off for the hosted route test. Record pass, fail, or untested, along with the setting, approximate event time, and visible message. Leave out exact coordinates and check-in links.

| Check | What to do | Expected outcome | Result |
| --- | --- | --- | --- |
| Maps share | Share a public place from Maps and confirm. | Correct destination and usable routes before monitoring. | Pending on the updated APK |
| In-app destination | Pick a public place in Sentinel. Deny permission once, then retry. | Correct result. No monitoring before confirmation and permission. | Pending |
| Off-route while locked | Start by an expected route, then walk a normal public footpath away from every known route. | One off-route nudge after sustained clear evidence. Detail shows the GPS time at the nudge. | Pending |
| Long stop while locked | Set 30 seconds, start outdoors, and stay still. Repeat with the switch off. | One nudge during the first stop, no stop nudge with the switch off. Restore the usual wait. | Pending |
| Quiet behaviour | Check a short pause and an expected alternate on normal trips. | No stop nudge for the pause and no off-route nudge on the known route. | Pending |
| GPS loss and recovery | While monitoring in a stationary test, toggle phone location off, then back on. | Old route status clears. Fresh readings restore status. | Pending |
| Interrupted app | End Sentinel through Android's Active apps system control while monitoring. Reopen it. | Previous trip interrupted. A new trip starts only on request. | Pending |
| Normal use | After an ordinary trip, open Trip summary and record the counts. | Compare unexpected nudges and time with uncertain or paused GPS before changing thresholds. | Pending |
| Check-in preview and revoke | Preview a fresh point. Create a link and open it yourself first. Use End check-in link, then reload the page. | One timestamped point is visible before revocation. After revocation, the endpoint returns an ended-link status. No continuous location sharing. | Passed on Sentinel v0.9 with the Render backend |

Use the deterministic Android tests for reverse movement, crossings, and jumps. Treat the experimental turnaround toggle as uncalibrated until you have observations from ordinary trips.

Run `python -B -m desktop.evaluate` for the labelled **simulated** latency, miss, and false-alert baseline. Those figures describe these tiny fixtures. Compare actual locked-screen outcomes separately.
