import sys, threading, unittest
from decimal import Decimal
sys.path.insert(0, ".")
from apktrial_server.ledger import InsufficientBalanceError, Ledger, UnknownAccountError, hash_token


class LedgerTests(unittest.TestCase):
    def setUp(self):
        self.ledger = Ledger(":memory:")
        self.account, self.token = self.ledger.create_account()

    def test_token_is_stored_only_as_hash(self):
        found = self.ledger.account_for_token(self.token)
        self.assertEqual(found, self.account)
        self.assertIsNone(self.ledger.account_for_token("wrong-token"))
        row = self.ledger._db.execute("SELECT token_hash FROM accounts").fetchone()
        self.assertEqual(row[0], hash_token(self.token))
        self.assertNotIn(self.token, row[0])

    def test_no_tokens_without_grant(self):
        self.assertEqual(self.ledger.balance(self.account), Decimal(0))
        with self.assertRaises(InsufficientBalanceError):
            self.ledger.debit(self.account, "r1", "deepseek-v4-flash", 1, 0, 0)

    def test_grant_then_debit_exact(self):
        self.ledger.grant(self.account, Decimal(100), "trial")
        res = self.ledger.debit(self.account, "r1", "deepseek-v4-flash", 1_000_000, 0, 0)
        self.assertEqual(res.cost, Decimal("28.000000"))
        self.assertEqual(self.ledger.balance(self.account), Decimal("72.000000"))

    def test_fractional_tokens_are_kept(self):
        self.ledger.grant(self.account, Decimal("0.5"), "half")
        self.assertEqual(self.ledger.balance(self.account), Decimal("0.5"))

    def test_insufficient_balance_records_nothing(self):
        self.ledger.grant(self.account, Decimal(1), "small")
        with self.assertRaises(InsufficientBalanceError):
            self.ledger.debit(self.account, "r1", "deepseek-v4-flash", 1_000_000, 0, 0)
        self.assertEqual(self.ledger.balance(self.account), Decimal(1))
        self.assertEqual(self.ledger._db.execute("SELECT COUNT(*) FROM debits").fetchone()[0], 0)

    def test_idempotent_request_is_charged_once(self):
        self.ledger.grant(self.account, Decimal(100), "trial")
        first = self.ledger.debit(self.account, "same", "deepseek-v4-flash", 1_000_000, 0, 0)
        second = self.ledger.debit(self.account, "same", "deepseek-v4-flash", 1_000_000, 0, 0)
        self.assertTrue(second.duplicate)
        self.assertFalse(first.duplicate)
        self.assertEqual(self.ledger.balance(self.account), Decimal("72.000000"))

    def test_balance_never_negative_under_concurrency(self):
        self.ledger.grant(self.account, Decimal(100), "trial")
        errors, ok = [], []

        def worker(i):
            try:
                self.ledger.debit(self.account, f"req-{i}", "deepseek-v4-flash", 1_000_000, 0, 0)
                ok.append(i)
            except InsufficientBalanceError:
                errors.append(i)

        threads = [threading.Thread(target=worker, args=(i,)) for i in range(10)]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        self.assertGreaterEqual(self.ledger.balance(self.account), Decimal(0))
        self.assertEqual(len(ok) * Decimal("28"), Decimal(100) - self.ledger.balance(self.account))
        self.assertEqual(len(ok) + len(errors), 10)

    def test_unknown_account(self):
        with self.assertRaises(UnknownAccountError):
            self.ledger.grant("nope", Decimal(1), "x")

    def test_bad_request_id_rejected(self):
        self.ledger.grant(self.account, Decimal(100), "trial")
        with self.assertRaises(ValueError):
            self.ledger.debit(self.account, "", "deepseek-v4-flash", 1, 0, 0)

    def test_grant_must_be_positive(self):
        with self.assertRaises(ValueError):
            self.ledger.grant(self.account, Decimal(0), "x")


if __name__ == "__main__":
    unittest.main()
