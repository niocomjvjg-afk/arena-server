import json, sys, threading, unittest, urllib.error, urllib.request
from decimal import Decimal
sys.path.insert(0, ".")
from apktrial_server.httpapi import make_server
from apktrial_server.ledger import Ledger

ADMIN = "test-admin-token"


class HttpApiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.ledger = Ledger(":memory:")
        cls.server = make_server("127.0.0.1", 0, cls.ledger, ADMIN)
        cls.base = f"http://127.0.0.1:{cls.server.server_address[1]}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def call(self, method, path, body=None, headers=None):
        data = json.dumps(body).encode("utf-8") if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method=method)
        req.add_header("Content-Type", "application/json")
        for k, v in (headers or {}).items():
            req.add_header(k, v)
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                return r.status, json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read().decode("utf-8"))

    def admin(self):
        return {"X-Admin-Token": ADMIN}

    def test_prices_are_public(self):
        status, body = self.call("GET", "/v1/prices")
        self.assertEqual(status, 200)
        self.assertIn("deepseek-v4-flash", body["prices"])
        self.assertEqual(body["apk_token_usd"], "0.005000")

    def test_admin_routes_need_token(self):
        status, _ = self.call("POST", "/v1/admin/accounts", {})
        self.assertEqual(status, 403)  # токен не передан — доступ запрещён
        status, _ = self.call("POST", "/v1/admin/accounts", {}, {"X-Admin-Token": "wrong"})
        self.assertEqual(status, 403)

    def test_full_flow(self):
        status, acc = self.call("POST", "/v1/admin/accounts", {}, self.admin())
        self.assertEqual(status, 201)
        token = acc["token"]
        auth = {"Authorization": f"Bearer {token}"}

        status, body = self.call("GET", "/v1/balance", None, auth)
        self.assertEqual((status, body["balance_apk"]), (200, "0.000000"))

        status, body = self.call("POST", "/v1/admin/grants",
                                 {"account_id": acc["account_id"], "amount": "10", "reason": "trial"}, self.admin())
        self.assertEqual(status, 201)

        status, body = self.call("POST", "/v1/usage",
                                 {"request_id": "a1", "model": "deepseek-v4-flash",
                                  "prompt_tokens": 1_000_000, "completion_tokens": 0}, auth)
        self.assertEqual(status, 402)  # 28 токенов нельзя списать с 10

        status, body = self.call("POST", "/v1/admin/grants",
                                 {"account_id": acc["account_id"], "amount": "100", "reason": "top-up"}, self.admin())
        status, body = self.call("POST", "/v1/usage",
                                 {"request_id": "a2", "model": "deepseek-v4-flash",
                                  "prompt_tokens": 1_000_000, "completion_tokens": 0}, auth)
        self.assertEqual((status, body["cost_apk"], body["balance_apk"]), (200, "28.000000", "82.000000"))

        status, body = self.call("POST", "/v1/usage",
                                 {"request_id": "a2", "model": "deepseek-v4-flash",
                                  "prompt_tokens": 1_000_000, "completion_tokens": 0}, auth)
        self.assertTrue(body["duplicate"])
        self.assertEqual(body["balance_apk"], "82.000000")

    def test_unpriced_model_rejected(self):
        _, acc = self.call("POST", "/v1/admin/accounts", {}, self.admin())
        auth = {"Authorization": f"Bearer {acc['token']}"}
        self.call("POST", "/v1/admin/grants", {"account_id": acc["account_id"], "amount": "5"}, self.admin())
        status, _ = self.call("POST", "/v1/usage",
                              {"request_id": "x", "model": "gpt-unknown", "prompt_tokens": 1,
                               "completion_tokens": 1}, auth)
        self.assertEqual(status, 400)

    def test_bad_token_rejected(self):
        status, _ = self.call("GET", "/v1/balance", None, {"Authorization": "Bearer nope"})
        self.assertEqual(status, 401)

    def test_bad_json_rejected(self):
        _, acc = self.call("POST", "/v1/admin/accounts", {}, self.admin())
        req = urllib.request.Request(self.base + "/v1/usage", data=b"not json", method="POST")
        req.add_header("Authorization", f"Bearer {acc['token']}")
        req.add_header("Content-Length", "8")
        try:
            urllib.request.urlopen(req, timeout=10)
            self.fail("ожидался 400")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 400)


if __name__ == "__main__":
    unittest.main()
