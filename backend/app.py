"""Private route lookup for the SENTINEL Android debug app."""

from asyncio import get_running_loop
from base64 import b64encode
from collections import deque
from contextlib import asynccontextmanager
from hashlib import sha256
import os
import re
from secrets import compare_digest, token_urlsafe
from time import monotonic, time
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import HTMLResponse, JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, ConfigDict, Field, StringConstraints

GOOGLE_ROUTES_URL = "https://routes.googleapis.com/directions/v2:computeRoutes"
ROUTE_FIELDS = "routes.routeLabels,routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline"
KEY_PATTERN = re.compile(r"[A-Za-z0-9_-]{15,160}")
TOKEN_PATTERN = re.compile(r"[A-Za-z0-9_-]{43}")
DURATION_PATTERN = re.compile(r"\d+(?:\.\d+)?s")
bearer = HTTPBearer(auto_error=False)


class Endpoint(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Coordinates(Endpoint):
    latitude: Annotated[float, Field(strict=True, ge=-90, le=90)]
    longitude: Annotated[float, Field(strict=True, ge=-180, le=180)]

    def waypoint(self):
        return {"location": {"latLng": self.model_dump()}}


class PinDestination(Coordinates):
    kind: Literal["coordinates"]

    def waypoint(self):
        return {"location": {"latLng": self.model_dump(exclude={"kind"})}}


class AddressDestination(Endpoint):
    kind: Literal["address"]
    address: Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=400)]

    def waypoint(self):
        return {"address": self.address}


class PlaceDestination(Endpoint):
    kind: Literal["place_id"]
    place_id: Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{10,200}$")]

    def waypoint(self):
        return {"placeId": self.place_id}


class RouteRequest(Endpoint):
    origin: Coordinates
    destination: Annotated[PinDestination | AddressDestination | PlaceDestination, Field(discriminator="kind")]


class CheckInRequest(Coordinates):
    captured_at_ms: Annotated[int, Field(strict=True, gt=0)]
    accuracy_m: Annotated[float, Field(strict=True, ge=0, le=100)]


class CheckInAccess(Endpoint):
    token: Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{43}$")]


CHECK_IN_SCRIPT = """
async function showPoint() {
  const status = document.getElementById("status");
  const map = document.getElementById("map");
  map.hidden = true;
  map.removeAttribute("href");
  try {
    const r = await fetch("/check-in/read", {
      method: "POST", headers: {"Content-Type": "application/json"},
      body: JSON.stringify({token: location.hash.slice(1)}), cache: "no-store"
    });
    if (!r.ok) {
      status.textContent = r.status === 404 || r.status === 422
        ? "This check-in link has ended or is invalid." : "Check-in unavailable. Refresh to retry.";
    } else {
      const {point, expires_at_ms: expires} = await r.json();
      status.textContent = "Location at " + new Date(point.captured_at_ms).toLocaleString()
        + " · accuracy about " + Math.ceil(point.accuracy_m) + " m. Link expires at "
        + new Date(expires).toLocaleTimeString() + ".";
      map.href = "https://www.google.com/maps/search/?api=1&query="
        + encodeURIComponent(point.latitude + "," + point.longitude);
      map.hidden = false;
    }
  } catch (_) {
    status.textContent = "Check-in unavailable. Refresh to retry.";
  }
}
showPoint();
setInterval(showPoint, 15000);
"""
CHECK_IN_PAGE = """<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Sentinel check-in</title></head><body><main>
<h1>Sentinel check-in</h1><p>One shared position. The location does not update live.</p>
<p id="status" role="status">Checking the link…</p>
<a id="map" rel="noreferrer" hidden>Open shared position in Google Maps</a>
</main><script>""" + CHECK_IN_SCRIPT + "</script></body></html>"
CHECK_IN_HEADERS = {
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "Content-Security-Policy": "default-src 'none'; connect-src 'self'; frame-ancestors 'none'; "
    "script-src 'sha256-" + b64encode(sha256(CHECK_IN_SCRIPT.encode()).digest()).decode() + "'",
}

class Route(BaseModel):
    kind: Literal["default", "alternate"]
    distance_meters: Annotated[int, Field(strict=True, ge=0)]
    duration_seconds: Annotated[float, Field(ge=0, allow_inf_nan=False)]
    encoded_polyline: Annotated[str, Field(min_length=1, max_length=200_000)]


class Routes(BaseModel):
    routes: list[Route]


def read_google_routes(payload: dict) -> Routes:
    routes = []
    for index, route in enumerate(payload.get("routes", [])):
        labels = route.get("routeLabels", [])
        kind = "alternate" if "DEFAULT_ROUTE_ALTERNATE" in labels else "default"
        if not labels and index > 0:
            kind = "alternate"
        duration = route["duration"]
        if not DURATION_PATTERN.fullmatch(duration):
            raise ValueError("Invalid route duration.")
        routes.append(Route(
            kind=kind,
            distance_meters=route.get("distanceMeters", 0),
            duration_seconds=float(duration[:-1]),
            encoded_polyline=route["polyline"]["encodedPolyline"],
        ))
    if len(routes) > 4:
        raise ValueError("Unexpected number of routes.")
    return Routes(routes=routes)


def create_app(google_key: str, pairing_token: str, *, transport: httpx.AsyncBaseTransport | None = None,
               requests_per_minute: int = 0):
    if not KEY_PATTERN.fullmatch(google_key) or not TOKEN_PATTERN.fullmatch(pairing_token):
        raise RuntimeError("Set the local Google key and pairing token using backend/setup_local.py.")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(12, connect=5), transport=transport, follow_redirects=False
        ) as client:
            app.state.google_client = client
            yield

    app = FastAPI(title="SENTINEL routing", lifespan=lifespan)
    request_times = deque()
    active_check_in = None
    expiry_timer = None

    def remove_check_in():
        nonlocal active_check_in, expiry_timer
        active_check_in = None
        if expiry_timer is not None:
            expiry_timer.cancel()
            expiry_timer = None

    def authorize(credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)]):
        if credentials is None or not TOKEN_PATTERN.fullmatch(credentials.credentials) or not compare_digest(
            credentials.credentials, pairing_token
        ):
            raise HTTPException(status_code=401, detail="Pair the phone with this backend.",
                                headers={"WWW-Authenticate": "Bearer"})

    @app.exception_handler(RequestValidationError)
    async def invalid_request(_request, _error):
        return JSONResponse(status_code=422, content={"detail": "Check the origin and destination."})

    @app.get("/health")
    def health():
        return {"status": "ready"}

    @app.post("/routes", dependencies=[Depends(authorize)])
    async def routes(data: RouteRequest, request: Request, response: Response) -> Routes:
        response.headers["Cache-Control"] = "no-store"
        if requests_per_minute:
            now = monotonic()
            while request_times and now - request_times[0] >= 60:
                request_times.popleft()
            if len(request_times) >= requests_per_minute:
                raise HTTPException(429, "Too many route lookups. Try again in a minute.",
                                    headers={"Retry-After": "60"})
            request_times.append(now)
        try:
            google = await request.app.state.google_client.post(
                GOOGLE_ROUTES_URL,
                headers={"X-Goog-Api-Key": google_key, "X-Goog-FieldMask": ROUTE_FIELDS},
                json={
                    "origin": data.origin.waypoint(),
                    "destination": data.destination.waypoint(),
                    "travelMode": "DRIVE",
                    "computeAlternativeRoutes": True,
                    "polylineQuality": "HIGH_QUALITY",
                },
            )
        except httpx.TimeoutException:
            raise HTTPException(504, "Google Maps took too long to respond.") from None
        except httpx.RequestError:
            raise HTTPException(502, "Could not reach Google Maps.") from None

        if google.status_code == 429:
            raise HTTPException(503, "Google Maps route quota is temporarily unavailable.")
        if google.status_code in (400, 401, 403):
            raise HTTPException(502, "Google Maps rejected the route request. Check the PC setup.")
        if google.status_code != 200:
            raise HTTPException(502, "Google Maps could not calculate a route.")
        try:
            return read_google_routes(google.json())
        except (ValueError, KeyError, TypeError, AttributeError):
            raise HTTPException(502, "Google Maps returned an unreadable route.") from None

    @app.post("/check-ins", dependencies=[Depends(authorize)])
    async def issue_check_in(data: CheckInRequest, response: Response):
        nonlocal active_check_in, expiry_timer
        response.headers["Cache-Control"] = "no-store"
        now = int(time() * 1000)
        if abs(now - data.captured_at_ms) > 120_000:
            raise HTTPException(422, "This location is too old to share.")
        token = token_urlsafe(32)
        expires = now + 600_000
        remove_check_in()
        active_check_in = (token, expires, data)
        expiry_timer = get_running_loop().call_later(600, remove_check_in)
        return {"token": token, "expires_at_ms": expires}

    @app.delete("/check-ins", dependencies=[Depends(authorize)], status_code=204, response_class=Response)
    async def end_check_in():
        remove_check_in()

    @app.get("/check-in", response_class=HTMLResponse)
    async def check_in_page():
        return HTMLResponse(CHECK_IN_PAGE, headers=CHECK_IN_HEADERS)

    @app.post("/check-in/read")
    async def read_check_in(data: CheckInAccess, response: Response):
        response.headers["Cache-Control"] = "no-store"
        if active_check_in is not None:
            token, expiry, point = active_check_in
            if expiry <= int(time() * 1000):
                remove_check_in()
            elif compare_digest(data.token, token):
                return {"point": point, "expires_at_ms": expiry}
        raise HTTPException(404, "This check-in link has ended.")

    return app


def from_environment():
    return create_app(
        os.environ.get("SENTINEL_GOOGLE_ROUTES_KEY", ""),
        os.environ.get("SENTINEL_PAIRING_TOKEN", ""),
        requests_per_minute=max(0, int(os.environ.get("SENTINEL_ROUTE_REQUESTS_PER_MINUTE", "0"))),
    )
