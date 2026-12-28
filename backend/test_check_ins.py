import time
import unittest
from unittest.mock import patch

from fastapi.testclient import TestClient

from backend.app import create_app


class CheckInTests(unittest.TestCase):
    def setUp(self):
        self.auth = {"Authorization": "Bearer " + "a" * 43}
        self.client = self.enterContext(TestClient(create_app("application-test-key", "a" * 43)))
        self.point = {"latitude": 28.61, "longitude": 77.2, "accuracy_m": 9,
                      "captured_at_ms": int(time.time() * 1000)}

    def test_private_owner_and_revocation(self):
        self.assertEqual(self.client.post("/check-ins", json=self.point).status_code, 401)
        created = self.client.post("/check-ins", json=self.point, headers=self.auth)
        self.assertEqual(created.status_code, 200)
        token = {"token": created.json()["token"]}
        read = self.client.post("/check-in/read", json=token)
        self.assertEqual(read.json()["point"], self.point)
        self.assertEqual(read.headers["Cache-Control"], "no-store")
        self.assertEqual(self.client.delete("/check-ins").status_code, 401)
        self.assertEqual(self.client.delete("/check-ins", headers=self.auth).status_code, 204)
        self.assertEqual(self.client.post("/check-in/read", json=token).status_code, 404)

    def test_replacement_expiry_and_stale_capture(self):
        first = self.client.post("/check-ins", json=self.point, headers=self.auth).json()
        second = self.client.post("/check-ins", json=self.point, headers=self.auth).json()
        self.assertEqual(self.client.post("/check-in/read", json={"token": first["token"]}).status_code, 404)
        with patch("backend.app.time", return_value=second["expires_at_ms"] / 1000):
            self.assertEqual(self.client.post("/check-in/read", json={"token": second["token"]}).status_code, 404)
            self.assertEqual(self.client.post("/check-ins", json=self.point, headers=self.auth).status_code, 422)

    def test_view_does_not_include_location_or_allow_external_scripts(self):
        page = self.client.get("/check-in")
        self.assertEqual(page.status_code, 200)
        self.assertEqual(page.headers["Referrer-Policy"], "no-referrer")
        self.assertIn("default-src 'none'", page.headers["Content-Security-Policy"])
        self.assertNotIn(str(self.point["latitude"]), page.text)
