# Local routing backend

Run these in PowerShell from the SENTINEL repository root. Python 3.11 or newer is recommended.

```powershell
python -m pip install -r backend/requirements.txt
python backend/setup_local.py
python -m uvicorn backend.app:from_environment --factory --env-file backend/.env --host 127.0.0.1 --port 8765 --no-access-log
```

Paste the Google Maps Demo Key once on your PC. Setup stores it in the local, Git-ignored `backend/.env` and prints a separate pairing code. Keep that file and the pairing code private. Running setup again shows the existing code without asking for the Google key. Keep the server bound to loopback for this test.

With the server running and your Android phone connected by USB, enable USB debugging and approve your PC when Android prompts. In a second PowerShell window:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb reverse tcp:8765 tcp:8765
```

Install the latest debug APK and use **Pair routing backend** to save the code once. Share a destination from Maps, confirm it, and tap **Get driving routes**. Repeat with a different destination to check that pairing persists. If you disconnect the cable, re-run the reverse command after reconnecting.

**What the server handles.** The phone sends one origin and destination when you tap the button. FastAPI checks the pairing code, requests driving routes from Google, and returns each route's type, distance in metres, estimated time in seconds, and encoded route line. The server does not store the request or routes in a database. Phone GPS updates and nudge preferences are separate from this request.

Run `python -B -m unittest -v backend.test_routes` to test against a simulated Google response. The loopback connection is for a USB debugging session. A hosted version needs HTTPS and its own authentication setup.
