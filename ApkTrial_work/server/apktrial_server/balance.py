"""Проверка баланса у провайдера (только провайдеры, которые отдают баланс обычным ключом)."""
from __future__ import annotations

import json
import urllib.request
from decimal import Decimal, InvalidOperation
from typing import Callable

DEEPSEEK_BALANCE_URL = "https://api.deepseek.com/user/balance"


def parse_deepseek_balance(body: dict) -> bool:
    """True, если аккаунт DeepSeek может тратить: is_available и есть положительный баланс."""
    if not body.get("is_available", False):
        return False
    infos = body.get("balance_infos") or []
    for info in infos:
        try:
            if Decimal(str(info.get("total_balance", "0"))) > 0:
                return True
        except (InvalidOperation, TypeError):
            continue
    return False


def fetch_json(url: str, api_key: str, timeout: float = 15.0) -> dict:
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {api_key}"}, method="GET")
    with urllib.request.urlopen(req, timeout=timeout) as resp:  # noqa: S310 — только https-адреса из списка
        return json.loads(resp.read().decode("utf-8"))


def deepseek_can_spend(api_key: str, fetch: Callable[[str, str], dict] = fetch_json) -> bool:
    return parse_deepseek_balance(fetch(DEEPSEEK_BALANCE_URL, api_key))
