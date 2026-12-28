# Routing backend

## Local setup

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

Run `python -B -m unittest -v backend.test_routes backend.test_check_ins` to test with a simulated Google response and locally exercise check-in expiry and revocation. The loopback connection is for a USB debugging session. A hosted version needs HTTPS and its own authentication setup.

## Render deployment

For Render, use the `sentinel-render` branch of this repository and create a Web Service with runtime **Python**, instance type **Free**, and root directory **backend**. Use these commands in the service settings:

| Setting | Value |
| --- | --- |
| Build command | `pip install -r requirements.txt` |
| Start command | `python -m uvicorn app:from_environment --factory --host 0.0.0.0 --port $PORT --no-access-log` |
| Health check path | `/health` |
| Environment variable | `SENTINEL_ROUTE_REQUESTS_PER_MINUTE=6` |

Set `SENTINEL_GOOGLE_ROUTES_KEY` to the existing personal Maps Demo Key for this evaluation. Generate a separate hosted pairing code locally with `python -c "import secrets; print(secrets.token_urlsafe(32))"` and set it as `SENTINEL_PAIRING_TOKEN`. Enter both as private server environment variables. Keep `.env` and the code out of Git.

When the service is healthy, install the latest Android build and open **Pair routing backend**. Save the HTTPS address and hosted pairing code. Leave the PC off and try a route request over mobile data. Render Free can sleep after 15 idle minutes, so the first request can take about a minute. Rejecting a wrong pairing code and getting routes with the right one are both part of the test.
