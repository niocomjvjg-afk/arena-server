"""Цены провайдеров и курс APK Trial.

Все суммы — Decimal. Округление стоимости всегда вверх (ROUND_CEILING): сервер не должен
недосписать, иначе токены APK Trial перестанут совпадать с реальными затратами.

Цены берутся только из официальной документации провайдера. Модель без записи здесь
не тарифицируется и не пропускается (см. UnpricedModelError).
"""
from __future__ import annotations

from dataclasses import dataclass
from decimal import Decimal, ROUND_CEILING
from typing import Iterable

MILLION = Decimal(1_000_000)
TOKEN_QUANT = Decimal("0.000001")

# Один токен APK Trial = один кредит Manus = $0,005 (4000 кредитов за $20, по нескольким источникам).
# Значение утверждает владелец проекта; перед выпуском сверить на manus.im/pricing.
APK_TOKEN_USD = Decimal("0.005")


class UnpricedModelError(Exception):
    """Модели нет в таблице проверенных цен."""


@dataclass(frozen=True)
class Price:
    cache_miss_per_m: Decimal
    cache_hit_per_m: Decimal
    output_per_m: Decimal
    source: str


# Проверенные цены: только официальные страницы провайдеров.
VERIFIED_PRICES: dict[str, Price] = {
    "deepseek-v4-flash": Price(
        cache_miss_per_m=Decimal("0.14"),
        cache_hit_per_m=Decimal("0.0028"),
        output_per_m=Decimal("0.28"),
        source="api-docs.deepseek.com/quick_start/pricing",
    ),
}


def is_verified(model: str) -> bool:
    return model in VERIFIED_PRICES


def cost_apk(model: str, prompt_tokens: int, completion_tokens: int, cache_hit_tokens: int) -> Decimal:
    """Стоимость запроса в токенах APK Trial, округлённая вверх до 6 знаков."""
    price = VERIFIED_PRICES.get(model)
    if price is None:
        raise UnpricedModelError(model)
    if prompt_tokens < 0 or completion_tokens < 0 or cache_hit_tokens < 0:
        raise ValueError("токены не могут быть отрицательными")
    hit = min(cache_hit_tokens, prompt_tokens)
    miss = prompt_tokens - hit
    usd = (
        Decimal(miss) * price.cache_miss_per_m
        + Decimal(hit) * price.cache_hit_per_m
        + Decimal(completion_tokens) * price.output_per_m
    ) / MILLION
    return (usd / APK_TOKEN_USD).quantize(TOKEN_QUANT, rounding=ROUND_CEILING)


@dataclass(frozen=True)
class PriceQuote:
    model: str
    usd_per_million: Decimal
    source: str
    trusted: bool


class NotConfirmedError(Exception):
    """Цену не удалось подтвердить двумя доверенными источниками."""


def confirm_price(quotes: Iterable[PriceQuote], *, min_sources: int = 2,
                  tolerance: Decimal = Decimal("0.01")) -> Decimal:
    """Цена принимается, только если её подтвердили минимум min_sources разных доверенных
    источников и все подтверждающие значения совпадают с опорным в пределах tolerance (1%)."""
    trusted: dict[str, PriceQuote] = {}
    for q in quotes:
        if q.trusted and q.source not in trusted:
            trusted[q.source] = q
    values = list(trusted.values())
    if len(values) < min_sources:
        raise NotConfirmedError(f"доверенных источников {len(values)}, нужно {min_sources}")
    base = values[0].usd_per_million
    agree = [q for q in values if abs(q.usd_per_million - base) <= base * tolerance]
    if len(agree) < min_sources:
        raise NotConfirmedError("значения источников расходятся больше допуска")
    return base
