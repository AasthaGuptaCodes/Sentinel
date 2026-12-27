"""Private route lookup for the SENTINEL Android debug app."""

from collections import deque
from contextlib import asynccontextmanager
import os
import re
from secrets import compare_digest
from time import monotonic
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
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

    return app


def from_environment():
    return create_app(
        os.environ.get("SENTINEL_GOOGLE_ROUTES_KEY", ""),
        os.environ.get("SENTINEL_PAIRING_TOKEN", ""),
        requests_per_minute=max(0, int(os.environ.get("SENTINEL_ROUTE_REQUESTS_PER_MINUTE", "0"))),
    )
