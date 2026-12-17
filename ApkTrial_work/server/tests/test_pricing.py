import sys, unittest
from decimal import Decimal
sys.path.insert(0, ".")
from apktrial_server import pricing as p


class PricingTests(unittest.TestCase):
    def test_million_miss_tokens_is_28_apk(self):
        self.assertEqual(p.cost_apk("deepseek-v4-flash", 1_000_000, 0, 0), Decimal("28.000000"))

    def test_cache_hit_is_cheaper_than_miss(self):
        miss = p.cost_apk("deepseek-v4-flash", 1_000_000, 0, 0)
        hit = p.cost_apk("deepseek-v4-flash", 1_000_000, 0, 1_000_000)
        self.assertLess(hit, miss)

    def test_output_tokens_are_priced(self):
        self.assertEqual(p.cost_apk("deepseek-v4-flash", 0, 1_000_000, 0), Decimal("56.000000"))

    def test_rounding_is_upward_never_under_charge(self):
        cost = p.cost_apk("deepseek-v4-flash", 1, 0, 0)
        self.assertGreater(cost, Decimal(0))
        self.assertEqual(cost, cost.quantize(Decimal("0.000001")))

    def test_hit_larger_than_prompt_is_clamped(self):
        self.assertEqual(p.cost_apk("deepseek-v4-flash", 10, 0, 999),
                         p.cost_apk("deepseek-v4-flash", 10, 0, 10))

    def test_unpriced_model_is_rejected(self):
        with self.assertRaises(p.UnpricedModelError):
            p.cost_apk("some-unknown-model", 1, 1, 0)

    def test_negative_tokens_rejected(self):
        with self.assertRaises(ValueError):
            p.cost_apk("deepseek-v4-flash", -1, 0, 0)

    def test_confirm_needs_two_trusted_sources(self):
        q = [p.PriceQuote("m", Decimal("1.00"), "a", True)]
        with self.assertRaises(p.NotConfirmedError):
            p.confirm_price(q)

    def test_confirm_accepts_agreeing_sources(self):
        q = [p.PriceQuote("m", Decimal("1.00"), "a", True),
             p.PriceQuote("m", Decimal("1.005"), "b", True)]
        self.assertEqual(p.confirm_price(q), Decimal("1.00"))

    def test_confirm_rejects_disagreeing_sources(self):
        q = [p.PriceQuote("m", Decimal("1.00"), "a", True),
             p.PriceQuote("m", Decimal("1.50"), "b", True)]
        with self.assertRaises(p.NotConfirmedError):
            p.confirm_price(q)

    def test_untrusted_sources_do_not_count(self):
        q = [p.PriceQuote("m", Decimal("1.00"), "a", True),
             p.PriceQuote("m", Decimal("1.00"), "blog", False)]
        with self.assertRaises(p.NotConfirmedError):
            p.confirm_price(q)

    def test_same_source_counted_once(self):
        q = [p.PriceQuote("m", Decimal("1.00"), "a", True),
             p.PriceQuote("m", Decimal("1.00"), "a", True)]
        with self.assertRaises(p.NotConfirmedError):
            p.confirm_price(q)


if __name__ == "__main__":
    unittest.main()
