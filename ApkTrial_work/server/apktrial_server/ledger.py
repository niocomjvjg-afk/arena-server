"""Журнал токенов APK Trial на SQLite.

Баланс = выданные токены − списания. Списание проходит в одной транзакции с проверкой остатка,
поэтому баланс не уходит в минус даже при параллельных запросах. Повторный request_id
не списывает токены второй раз (идемпотентность).
"""
from __future__ import annotations

import hashlib
import secrets
import sqlite3
import threading
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import Decimal

from . import pricing


class InsufficientBalanceError(Exception):
    pass


class UnknownAccountError(Exception):
    pass


@dataclass(frozen=True)
class DebitResult:
    cost: Decimal
    balance: Decimal
    duplicate: bool


def _now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


class Ledger:
    def __init__(self, path: str = ":memory:") -> None:
        self._lock = threading.Lock()
        self._db = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self._db.execute("PRAGMA journal_mode=WAL") if path != ":memory:" else None
        self._db.executescript(
            """
            CREATE TABLE IF NOT EXISTS accounts (
                id TEXT PRIMARY KEY,
                token_hash TEXT UNIQUE NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS grants (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                account_id TEXT NOT NULL REFERENCES accounts(id),
                amount TEXT NOT NULL,
                reason TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS debits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                account_id TEXT NOT NULL REFERENCES accounts(id),
                request_id TEXT NOT NULL,
                model TEXT NOT NULL,
                prompt_tokens INTEGER NOT NULL,
                completion_tokens INTEGER NOT NULL,
                cache_hit_tokens INTEGER NOT NULL,
                cost TEXT NOT NULL,
                created_at TEXT NOT NULL,
                UNIQUE(account_id, request_id)
            );
            """
        )

    # ---- аккаунты и выдача токенов (только администратор) -----------------------------

    def create_account(self) -> tuple[str, str]:
        """Возвращает (account_id, token). Токен показывается один раз, в базе только хэш."""
        account_id = secrets.token_hex(8)
        token = secrets.token_urlsafe(32)
        with self._lock:
            self._db.execute(
                "INSERT INTO accounts(id, token_hash, created_at) VALUES (?,?,?)",
                (account_id, hash_token(token), _now()),
            )
        return account_id, token

    def grant(self, account_id: str, amount: Decimal, reason: str) -> None:
        if amount <= 0:
            raise ValueError("сумма выдачи должна быть больше нуля")
        with self._lock:
            self._require_account(account_id)
            self._db.execute(
                "INSERT INTO grants(account_id, amount, reason, created_at) VALUES (?,?,?,?)",
                (account_id, str(amount), reason, _now()),
            )

    # ---- чтение и списание --------------------------------------------------------------

    def account_for_token(self, token: str) -> str | None:
        row = self._db.execute(
            "SELECT id FROM accounts WHERE token_hash = ?", (hash_token(token),)
        ).fetchone()
        return row[0] if row else None

    def balance(self, account_id: str) -> Decimal:
        with self._lock:
            self._require_account(account_id)
            return self._balance_locked(account_id)

    def debit(self, account_id: str, request_id: str, model: str, prompt_tokens: int,
              completion_tokens: int, cache_hit_tokens: int) -> DebitResult:
        if not request_id or len(request_id) > 128:
            raise ValueError("request_id обязателен, до 128 символов")
        cost = pricing.cost_apk(model, prompt_tokens, completion_tokens, cache_hit_tokens)
        with self._lock:
            self._require_account(account_id)
            self._db.execute("BEGIN IMMEDIATE")
            try:
                existing = self._db.execute(
                    "SELECT cost FROM debits WHERE account_id=? AND request_id=?",
                    (account_id, request_id),
                ).fetchone()
                if existing:
                    self._db.execute("COMMIT")
                    return DebitResult(Decimal(existing[0]), self._balance_locked(account_id), True)
                balance = self._balance_locked(account_id)
                if balance < cost:
                    self._db.execute("ROLLBACK")
                    raise InsufficientBalanceError(str(balance))
                self._db.execute(
                    "INSERT INTO debits(account_id, request_id, model, prompt_tokens, completion_tokens,"
                    " cache_hit_tokens, cost, created_at) VALUES (?,?,?,?,?,?,?,?)",
                    (account_id, request_id, model, prompt_tokens, completion_tokens,
                     cache_hit_tokens, str(cost), _now()),
                )
                self._db.execute("COMMIT")
                return DebitResult(cost, balance - cost, False)
            except InsufficientBalanceError:
                raise
            except Exception:
                try:
                    self._db.execute("ROLLBACK")
                except sqlite3.Error:
                    pass
                raise

    # ---- внутреннее ---------------------------------------------------------------------

    def _require_account(self, account_id: str) -> None:
        if self._db.execute("SELECT 1 FROM accounts WHERE id=?", (account_id,)).fetchone() is None:
            raise UnknownAccountError(account_id)

    def _balance_locked(self, account_id: str) -> Decimal:
        total = Decimal(0)
        for (amount,) in self._db.execute("SELECT amount FROM grants WHERE account_id=?", (account_id,)):
            total += Decimal(amount)
        for (cost,) in self._db.execute("SELECT cost FROM debits WHERE account_id=?", (account_id,)):
            total -= Decimal(cost)
        return total
