import sys, unittest
sys.path.insert(0, ".")
from apktrial_server.balance import deepseek_can_spend, parse_deepseek_balance


class BalanceTests(unittest.TestCase):
    def test_available_with_positive_balance(self):
        body = {"is_available": True, "balance_infos": [{"currency": "USD", "total_balance": "2.50"}]}
        self.assertTrue(parse_deepseek_balance(body))

    def test_zero_balance_blocks(self):
        body = {"is_available": True, "balance_infos": [{"currency": "USD", "total_balance": "0.00"}]}
        self.assertFalse(parse_deepseek_balance(body))

    def test_not_available_blocks(self):
        body = {"is_available": False, "balance_infos": [{"total_balance": "10"}]}
        self.assertFalse(parse_deepseek_balance(body))

    def test_garbage_balance_blocks(self):
        body = {"is_available": True, "balance_infos": [{"total_balance": "abc"}]}
        self.assertFalse(parse_deepseek_balance(body))

    def test_fetch_is_injected(self):
        calls = []
        def fake(url, key):
            calls.append((url, key))
            return {"is_available": True, "balance_infos": [{"total_balance": "1"}]}
        self.assertTrue(deepseek_can_spend("KEY", fetch=fake))
        self.assertEqual(calls, [("https://api.deepseek.com/user/balance", "KEY")])


if __name__ == "__main__":
    unittest.main()
