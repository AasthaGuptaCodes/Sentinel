import json
import unittest

import httpx
from fastapi.testclient import TestClient

from backend.app import GOOGLE_ROUTES_URL, create_app


class RoutingTests(unittest.TestCase):
    def setUp(self):
        self.key = "application-test-key"
        self.token = "a" * 43
        self.calls = []
        self.upstream = httpx.Response(200, json={"routes": []})

        def google(request):
            self.calls.append(request)
            return self.upstream

        self.client = self.enterContext(TestClient(create_app(
            self.key, self.token, transport=httpx.MockTransport(google)
        )))
        self.payload = {
            "origin": {"latitude": 28.67, "longitude": 77.45},
            "destination": {"kind": "coordinates", "latitude": 28.66, "longitude": 77.48},
        }
        self.headers = {"Authorization": f"Bearer {self.token}"}

    def test_unauthorized_request_never_calls_google(self):
        for value in ("", "Bearer " + "b" * 43):
            response = self.client.post("/routes", json=self.payload, headers={"Authorization": value})
            self.assertEqual(response.status_code, 401)
        self.assertEqual(self.calls, [])

    def test_routes_keep_geometry_and_send_only_server_auth_to_google(self):
        self.upstream = httpx.Response(200, json={"routes": [
            {"routeLabels": ["DEFAULT_ROUTE"], "distanceMeters": 7952, "duration": "1025.5s",
             "polyline": {"encodedPolyline": "first"}},
            {"routeLabels": ["DEFAULT_ROUTE_ALTERNATE"], "distanceMeters": 8113, "duration": "1090s",
             "polyline": {"encodedPolyline": "second"}},
        ]})
        response = self.client.post("/routes", json=self.payload, headers=self.headers)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers["Cache-Control"], "no-store")
        self.assertEqual(response.json()["routes"], [
            {"kind": "default", "distance_meters": 7952, "duration_seconds": 1025.5,
             "encoded_polyline": "first"},
            {"kind": "alternate", "distance_meters": 8113, "duration_seconds": 1090,
             "encoded_polyline": "second"},
        ])
        self.assertEqual(len(self.calls), 1)
        sent = self.calls[0]
        self.assertEqual(str(sent.url), GOOGLE_ROUTES_URL)
        self.assertEqual(sent.headers["X-Goog-Api-Key"], self.key)
        self.assertNotIn("Authorization", sent.headers)
        body = json.loads(sent.content)
        self.assertEqual(body["origin"]["location"]["latLng"], self.payload["origin"])
        self.assertEqual(body["destination"]["location"]["latLng"]["longitude"], 77.48)
        self.assertTrue(body["computeAlternativeRoutes"])

    def test_accepts_addresses_and_place_ids(self):
        cases = [
            ({"kind": "address", "address": "Public library, Ghaziabad"},
             {"address": "Public library, Ghaziabad"}),
            ({"kind": "place_id", "place_id": "ExamplePlace123"}, {"placeId": "ExamplePlace123"}),
        ]
        for destination, expected in cases:
            response = self.client.post("/routes", json=self.payload | {"destination": destination},
                                        headers=self.headers)
            self.assertEqual(response.json(), {"routes": []})
            self.assertEqual(json.loads(self.calls[-1].content)["destination"], expected)

    def test_invalid_coordinates_do_not_echo_inputs_or_call_google(self):
        self.payload["origin"]["latitude"] = 112.345678
        response = self.client.post("/routes", json=self.payload, headers=self.headers)
        self.assertEqual(response.status_code, 422)
        self.assertNotIn("112.345678", response.text)
        self.assertEqual(self.calls, [])

    def test_upstream_errors_are_sanitized(self):
        for code, expected in [(403, 502), (429, 503), (500, 502)]:
            self.upstream = httpx.Response(code, text="key-or-private-address")
            response = self.client.post("/routes", json=self.payload, headers=self.headers)
            self.assertEqual(response.status_code, expected)
            self.assertNotIn("key-or-private-address", response.text)

    def test_malformed_route_response_is_unavailable(self):
        self.upstream = httpx.Response(200, json={"routes": [{"duration": "1s"}]})
        response = self.client.post("/routes", json=self.payload, headers=self.headers)
        self.assertEqual(response.status_code, 502)

    def test_hosted_lookup_limit_rejects_extra_calls_before_google(self):
        limited = create_app(self.key, self.token, requests_per_minute=1,
                             transport=httpx.MockTransport(self.record_empty_response))
        with TestClient(limited) as client:
            self.assertEqual(client.post("/routes", json=self.payload, headers=self.headers).status_code, 200)
            response = client.post("/routes", json=self.payload, headers=self.headers)
            self.assertEqual(response.status_code, 429)
            self.assertEqual(response.headers["Retry-After"], "60")
        self.assertEqual(len(self.calls), 1)

    def record_empty_response(self, request):
        self.calls.append(request)
        return httpx.Response(200, json={"routes": []})
