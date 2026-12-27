# SENTINEL Android handoff test

Open this folder in Android Studio with Android SDK 36.1 and JDK 17, then run the `app` module on an Android 12 or newer phone. Use the desktop replay separately for simulated detector tests.

1. In Google Maps, share a public named place to **SENTINEL**. The screen should show the correct destination.
2. Repeat for directions with intermediate stops. The screen should show the final destination only.
3. Repeat for an unnamed dropped pin. Compare the coordinates or tap **View destination in Maps** to check the pin.
4. Tap **Confirm destination**. Allow location while using the app, then check the displayed phone position and accuracy. Repeat with approximate location, denied permission, and location turned off.
5. Share a link the reader cannot identify. Check that it asks you to share the place again without a location prompt.

The app reads one current location with the screen open. Route lookup is a separate action. Live trip monitoring is a separate action and does not store location history.

## Test routes and notifications (debug build)

Follow the [local backend setup](../backend/README.md). Use **Pair routing backend** to save the phone pairing code once. After sharing and confirming a destination, tap **Get driving routes** to see the Google Maps route list. Use **Refresh location** if the fix has aged.

Tap **Send test notification** to check notification permission and delivery. Allow notifications if prompted, then swipe down to see the test message.

## Test an automatic nudge with the screen locked (debug build)

1. Open SENTINEL and tap **Start locked-screen test**. Allow notifications if Android asks. This test does not need a Maps link, location permission, or a key.
2. Once the ongoing **SENTINEL locked-screen test running** notification appears, lock the phone. Keep it locked for about 45 seconds.
3. Look for one **SENTINEL test · Off route** notification. If lock-screen previews are hidden, unlock and check the notification drawer. The ongoing notification disappears when the test ends, about 55 seconds after it starts.
4. Try a second run and tap **Stop test** in the ongoing notification before the 40-second mark. The ongoing notification should disappear and no new off-route notification should arrive.

This replay tests delivery with the screen locked. It uses simulated readings, so Android location delivery during a live trip still needs a phone test.

## Test live monitoring without USB after route lookup

1. With FastAPI and the USB tunnel running, share a destination, confirm it, and tap **Get driving routes**. The app needs usable route lines before it can start.
2. Tap **Start monitoring** while the app is open. Grant precise location and notifications if prompted. Check for the ongoing **SENTINEL monitoring** notification. Wait until the **GPS readings** count is above zero.
3. Unplug USB and lock the phone. On a normal walk or ride, check after a minute that the reading count increased. Route checks run locally after the trip starts. The phone displays **Location updates paused** if updates stop arriving.
4. Tap **Stop monitoring** on the ongoing notification. Check that the notification disappears and reopening the app shows **Monitoring is off**.
5. Use **Start locked-screen test** for a known off-route nudge. Keep the live test focused on GPS delivery on your phone.

**Monitoring settings** are saved on the phone and applied at the start of each trip. The current release supports off-route and missing-GPS nudges. The route lines and readings are not saved as trip history.
