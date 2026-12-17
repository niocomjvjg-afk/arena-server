"""HTTP API на стандартной библиотеке. Запускать ТОЛЬКО за HTTPS-прокси (nginx/caddy),
сам по себе сервер TLS не обслуживает.

Маршруты:
  GET  /v1/prices                         — проверенные цены (публично)
  GET  /v1/balance                        — баланс аккаунта (Bearer-токен аккаунта)
  POST /v1/usage                          — списание за запрос (Bearer-токен аккаунта)
  POST /v1/admin/accounts                 — создать аккаунт (заголовок X-Admin-Token)
  POST /v1/admin/grants                   — выдать токены (заголовок X-Admin-Token)
"""
from __future__ import annotations

import hmac
import json
import os
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from . import pricing
from .ledger import InsufficientBalanceError, Ledger, UnknownAccountError

MAX_BODY = 64 * 1024


def _money(value: Decimal) -> str:
    """Суммы всегда с 6 знаками: клиент не должен гадать о формате."""
    return format(value.quantize(Decimal("0.000001")), "f")


class ApiHandler(BaseHTTPRequestHandler):
    ledger: Ledger
    admin_token: str | None

    server_version = "APKTrialAPI/1"

    # ---- утилиты ------------------------------------------------------------------------

    def log_message(self, format, *args):  # без записи токенов в журнал
        return

    def _send(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self) -> dict | None:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_BODY:
            self._send(400, {"error": "неверный размер тела"})
            return None
        try:
            data = json.loads(self.rfile.read(length).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            self._send(400, {"error": "тело должно быть JSON"})
            return None
        if not isinstance(data, dict):
            self._send(400, {"error": "тело должно быть объектом"})
            return None
        return data

    def _account(self) -> str | None:
        auth = self.headers.get("Authorization", "")
        if not auth.startswith("Bearer "):
            self._send(401, {"error": "нужен Bearer-токен"})
            return None
        account_id = self.ledger.account_for_token(auth[len("Bearer "):].strip())
        if account_id is None:
            self._send(401, {"error": "неизвестный токен"})
            return None
        return account_id

    def _admin_ok(self) -> bool:
        if not self.admin_token:
            self._send(404, {"error": "не найдено"})
            return False
        given = self.headers.get("X-Admin-Token", "")
        if not hmac.compare_digest(given.encode("utf-8"), self.admin_token.encode("utf-8")):
            self._send(403, {"error": "доступ запрещён"})
            return False
        return True

    # ---- маршруты -----------------------------------------------------------------------

    def do_GET(self) -> None:  # noqa: N802
        if self.path == "/v1/prices":
            self._send(200, {"prices": {
                model: {
                    "cache_miss_per_million_usd": _money(p.cache_miss_per_m),
                    "cache_hit_per_million_usd": _money(p.cache_hit_per_m),
                    "output_per_million_usd": _money(p.output_per_m),
                    "source": p.source,
                } for model, p in pricing.VERIFIED_PRICES.items()
            }, "apk_token_usd": _money(pricing.APK_TOKEN_USD)})
            return
        if self.path == "/v1/balance":
            account_id = self._account()
            if account_id:
                self._send(200, {"balance_apk": _money(self.ledger.balance(account_id))})
            return
        self._send(404, {"error": "не найдено"})

    def do_POST(self) -> None:  # noqa: N802
        if self.path == "/v1/usage":
            self._usage()
        elif self.path == "/v1/admin/accounts":
            if self._admin_ok():
                account_id, token = self.ledger.create_account()
                self._send(201, {"account_id": account_id, "token": token})
        elif self.path == "/v1/admin/grants":
            if self._admin_ok():
                self._grant()
        else:
            self._send(404, {"error": "не найдено"})

    def _usage(self) -> None:
        account_id = self._account()
        if account_id is None:
            return
        body = self._read_json()
        if body is None:
            return
        try:
            model = str(body["model"])
            prompt = int(body["prompt_tokens"])
            completion = int(body["completion_tokens"])
            hit = int(body.get("cache_hit_tokens", 0))
            request_id = str(body["request_id"])
        except (KeyError, TypeError, ValueError):
            self._send(400, {"error": "нужны model, prompt_tokens, completion_tokens, request_id"})
            return
        try:
            result = self.ledger.debit(account_id, request_id, model, prompt, completion, hit)
        except pricing.UnpricedModelError:
            self._send(400, {"error": "модель не в таблице проверенных цен"})
        except InsufficientBalanceError:
            self._send(402, {"error": "недостаточно токенов APK Trial"})
        except ValueError as exc:
            self._send(400, {"error": str(exc)})
        else:
            self._send(200, {"cost_apk": _money(result.cost), "balance_apk": _money(result.balance),
                             "duplicate": result.duplicate})

    def _grant(self) -> None:
        body = self._read_json()
        if body is None:
            return
        try:
            account_id = str(body["account_id"])
            amount = Decimal(str(body["amount"]))
            reason = str(body.get("reason", ""))[:200]
        except (KeyError, InvalidOperation, ValueError):
            self._send(400, {"error": "нужны account_id и amount"})
            return
        try:
            self.ledger.grant(account_id, amount, reason)
        except UnknownAccountError:
            self._send(404, {"error": "аккаунт не найден"})
        except ValueError as exc:
            self._send(400, {"error": str(exc)})
        else:
            self._send(201, {"balance_apk": _money(self.ledger.balance(account_id))})


def make_server(host: str, port: int, ledger: Ledger, admin_token: str | None) -> ThreadingHTTPServer:
    handler = type("BoundApiHandler", (ApiHandler,), {"ledger": ledger, "admin_token": admin_token})
    return ThreadingHTTPServer((host, port), handler)


def main() -> None:
    db_path = os.environ.get("APKTRIAL_DB", "apktrial.sqlite3")
    admin_token = os.environ.get("APKTRIAL_ADMIN_TOKEN") or None
    host = os.environ.get("APKTRIAL_HOST", "127.0.0.1")
    port = int(os.environ.get("APKTRIAL_PORT", "8080"))
    server = make_server(host, port, Ledger(db_path), admin_token)
    print(f"APK Trial API на {host}:{port} (за HTTPS-прокси)")
    server.serve_forever()


if __name__ == "__main__":
    main()
