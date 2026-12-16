#!/usr/bin/env python3
"""CryptoRadar App 2.31 release gate checks (stdlib only).

Checks:
  1. versionName / versionCode in app/build.gradle.kts match the release expectation;
  2. shipped research bundle equals the archive copy byte-for-byte and is strict JSON;
  3. research permission consistency (no model admitted / signals disabled);
  4. Room v5 schema export exists alongside the explicit 4->5 migration;
  5. no signing keys / keystore.properties / local.properties are tracked by git;
  6. optional APK path: zip contains the identical research bundle and prints SHA-256;
  7. App 2.3 read-only exchange boundary: GET-only allowlist, no write endpoints/methods;
  8. encrypted credential storage only (no plaintext API key keys in settings DataStore);
  9. App 2.31 local account trajectory: analyzer + card present, honest unpriced/return copy.
Exit code 0 only when every check passes.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSET = ROOT / "app/src/main/assets/research_bundle.json"
ARCHIVE = ROOT / "CryptoRadar_2.1/RELEASE/app_research_bundle.json"
SCHEMA_DIR = ROOT / "app/schemas/com.cryptoradar.app.data.local.room.CryptoRadarDatabase"
DB_FILE = ROOT / "app/src/main/java/com/cryptoradar/app/data/local/room/CryptoRadarDatabase.kt"


def fail(msg: str) -> None:
    print(f"FAIL: {msg}")
    sys.exit(1)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def check_version(expect_name: str, expect_code: int) -> None:
    text = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if not name or not code:
        fail("versionName/versionCode not found in app/build.gradle.kts")
    if name.group(1) != expect_name or int(code.group(1)) != expect_code:
        fail(
            f"version mismatch: found {name.group(1)}/{code.group(1)}, "
            f"expected {expect_name}/{expect_code}"
        )
    print(f"PASS version {name.group(1)} (versionCode {code.group(1)})")


def check_research() -> None:
    asset_bytes = ASSET.read_bytes()
    archive_bytes = ARCHIVE.read_bytes()
    if asset_bytes != archive_bytes:
        fail("app asset research_bundle.json differs from CryptoRadar_2.1 archive copy")
    try:
        parsed = json.loads(
            asset_bytes.decode("utf-8"),
            parse_constant=lambda token: (_ for _ in ()).throw(ValueError(f"non-RFC8259 token {token}")),
        )
    except Exception as exc:  # noqa: BLE001
        fail(f"research bundle is not strict JSON: {exc}")
    meta = parsed.get("meta", {})
    admission = parsed.get("admission", {})
    gates = admission.get("strategy_gates", {})
    if meta.get("research_status") != "RESEARCH_OBSERVATION":
        fail(f"unexpected research_status {meta.get('research_status')}")
    if meta.get("signals_enabled") is not False or meta.get("auto_trading_enabled") is not False:
        fail("research bundle signals/auto-trading flags must stay disabled")
    if int(gates.get("models_admitted", -1)) != 0:
        fail("strategy gate models_admitted must remain 0")
    if str(admission.get("strategy_decision", "")).upper() == "PASS":
        fail("strategy decision must not claim PASS while models_admitted is 0")
    print(
        "PASS research bundle: strict JSON, archive-identical, "
        f"sha256={sha256_bytes(asset_bytes)[:16]}…, "
        f"raw_task_pass={sum(1 for t in admission.get('tasks', []) if str(t.get('decision')).upper() == 'PASS')}, "
        "model_admitted=0, signals_enabled=false"
    )


def check_room() -> None:
    schema = SCHEMA_DIR / "5.json"
    if not schema.is_file():
        fail("Room v5 schema export missing: app/schemas/.../5.json")
    db = DB_FILE.read_text(encoding="utf-8")
    if "version = 5" not in db or "MIGRATION_4_5" not in db:
        fail("CryptoRadarDatabase must be version 5 with explicit MIGRATION_4_5")
    if "fallbackToDestructiveMigration" in db:
        fail("destructive migration is forbidden")
    schema_json = json.loads(schema.read_text(encoding="utf-8"))
    tables = {e["tableName"] for e in schema_json.get("database", {}).get("entities", [])}
    if "risk_audit_events" not in tables:
        fail("risk_audit_events missing from Room v5 schema")
    print("PASS Room v5 schema + explicit migration 4->5 present")


def check_secrets() -> None:
    try:
        tracked = subprocess.check_output(["git", "ls-files"], cwd=ROOT, text=True).splitlines()
    except Exception as exc:  # noqa: BLE001
        fail(f"git ls-files failed: {exc}")
    forbidden = [
        p for p in tracked
        if p.endswith((".jks", ".keystore"))
        or Path(p).name in {"keystore.properties", "local.properties"}
        or "google-services.json" in p
    ]
    if forbidden:
        fail(f"secret/credential files tracked in git: {forbidden}")
    print(f"PASS secret scan ({len(tracked)} tracked files, 0 credential files)")


def check_readonly_exchange_layer() -> None:
    exchange_dir = ROOT / "app/src/main/java/com/cryptoradar/app/data/exchange"
    sources = {p.name: p.read_text(encoding="utf-8") for p in exchange_dir.rglob("*.kt")}
    if not sources:
        fail("exchange layer sources missing")
    joined = "\n".join(sources.values())
    for token in (".post(", ".delete(", ".patch(", "RequestBody"):
        if token in joined:
            fail(f"read-only exchange layer contains forbidden write construct {token}")
    for endpoint in (
        "/api/v5/trade/order",
        "/api/v5/asset/withdrawal",
        "/api/v5/asset/transfer",
        "/api/v5/account/set-leverage",
    ):
        if f'"{endpoint}"' in joined:
            fail(f"read-only exchange layer contains write endpoint {endpoint}")
    guard = sources.get("OkxReadOnlyGuard.kt", "")
    for path in ("/api/v5/account/config", "/api/v5/account/balance", "/api/v5/asset/balances"):
        if f'"{path}"' not in guard:
            fail(f"read-only allowlist missing {path}")
    adapter = sources.get("ExchangeAdapter.kt", "")
    for name in ("placeOrder", "cancelOrder", "withdraw", "transfer", "setLeverage", "borrow", "repay"):
        if f"fun {name}" in adapter:
            fail(f"ExchangeAdapter exposes write capability {name}")
    store = (ROOT / "app/src/main/java/com/cryptoradar/app/data/secure/ExchangeCredentialStore.kt").read_text(encoding="utf-8")
    if "cryptoradar_credentials" not in store or "cipher.encrypt" not in store:
        fail("credential store must persist ciphertext in the dedicated DataStore")
    settings_store = (ROOT / "app/src/main/java/com/cryptoradar/app/data/local/SettingsDataStore.kt").read_text(encoding="utf-8")
    for forbidden in ("okx_api_key", "okx_secret_key", "okx_passphrase"):
        if forbidden in settings_store:
            fail(f"exchange credential plaintext key {forbidden} must not exist in SettingsDataStore")
    print("PASS read-only exchange boundary (GET allowlist, no write methods/endpoints, encrypted credentials)")


def check_account_ai_v2() -> None:
    engine_dir = ROOT / "app/src/main/java/com/cryptoradar/app/domain/engine"
    required = [
        "PortfolioStructureAnalyzer.kt",
        "AccountDataQualityAnalyzer.kt",
        "AccountHistoryAnalyzer.kt",
        "AssetCorrelationAnalyzer.kt",
        "MarketRegimeContextBuilder.kt",
        "PortfolioStressAnalyzer.kt",
        "PortfolioEvidenceRegistry.kt",
        "PortfolioAiContextV2Builder.kt",
        "PortfolioAiContractParserV2.kt",
        "PortfolioAiResponseValidator.kt",
    ]
    missing = [name for name in required if not (engine_dir / name).is_file()]
    if missing:
        fail(f"App 2.3 AI v2 modules missing: {missing}")
    deepseek = (ROOT / "app/src/main/java/com/cryptoradar/app/data/repository/DeepSeekRepository.kt").read_text(encoding="utf-8")
    if "portfolioOpinionV2(" not in deepseek or "buildPortfolioOpinionV2SystemPrompt()" not in deepseek:
        fail("DeepSeek v2 account analysis call / fixed system prompt missing")
    if "buildPortfolioOpinionSystemPrompt" in deepseek or "portfolioOpinion(" in deepseek:
        fail("legacy v1 portfolio opinion path must be removed")
    builder = (engine_dir / "PortfolioAiContextV2Builder.kt").read_text(encoding="utf-8")
    for forbidden in ("\"apiKey\"", "secretKey", "passphrase", "accountAlias", "?:"):
        if forbidden == "?:":
            continue
        if forbidden in builder:
            fail(f"AI v2 context builder must not include credential field {forbidden}")
    if "account_analysis.v2" not in (engine_dir / "PortfolioAiContextV2Builder.kt").read_text(encoding="utf-8") and             "account_analysis.v2" not in (ROOT / "app/src/main/java/com/cryptoradar/app/domain/model/AccountAnalysisModels.kt").read_text(encoding="utf-8"):
        fail("account_analysis.v2 contract version missing")
    history = (ROOT / "app/src/main/java/com/cryptoradar/app/data/local/AccountAnalysisHistoryStore.kt").is_file()
    if not history:
        fail("bounded account analysis history store missing")
    print("PASS account AI v2 boundaries (versioned contracts, evidence validator, modular analyzers, no legacy v1 path)")


def check_account_history() -> None:
    """App 2.31: local trajectory stays honest about unpriced assets and flows."""
    engine = ROOT / "app/src/main/java/com/cryptoradar/app/domain/engine/AccountEquityHistoryAnalyzer.kt"
    models = ROOT / "app/src/main/java/com/cryptoradar/app/domain/model/AccountHistoryModels.kt"
    card = ROOT / "app/src/main/java/com/cryptoradar/app/ui/AccountHistoryCard.kt"
    missing = [p.name for p in (engine, models, card) if not p.is_file()]
    if missing:
        fail(f"App 2.31 account history modules missing: {missing}")
    engine_src = engine.read_text(encoding="utf-8")
    card_src = card.read_text(encoding="utf-8")
    for token in ("INCOMPLETE_UNPRICED", "FUTURE_TOLERANCE_MILLIS", "distinctBy"):
        if token not in engine_src:
            fail(f"account history analyzer missing required guard {token}")
    if "不代表投资收益" not in (engine_src + "\n" + card_src) or "未估值" not in card_src:
        fail("account history card must disclose flow/return and unpriced semantics")
    if "AccountEquityHistoryAnalyzer.analyze" not in card_src:
        fail("account history card must use the pure local analyzer")
    overview = (ROOT / "app/src/main/java/com/cryptoradar/app/ui/OverviewScreen.kt").read_text(encoding="utf-8")
    if "AccountHistoryCard(" not in overview:
        fail("overview must render the account history card")
    vm = (ROOT / "app/src/main/java/com/cryptoradar/app/ui/RadarViewModel.kt").read_text(encoding="utf-8")
    if "val accountHistory: List<CompactAccountSnapshot>" not in vm:
        fail("RadarUiState must expose local account history")
    if "fun clearAccountHistory(" not in vm:
        fail("ViewModel must expose an explicit local account-history reset")
    store = (ROOT / "app/src/main/java/com/cryptoradar/app/data/local/AccountAnalysisHistoryStore.kt").read_text(encoding="utf-8")
    if "suspend fun clear()" not in store:
        fail("account history store must support clearing local history")
    policy = (ROOT / "app/src/main/java/com/cryptoradar/app/data/local/AccountAnalysisHistoryCodec.kt").read_text(encoding="utf-8")
    if "candidate.unpricedAssetCount != 0" not in policy:
        fail("history policy must reject unpriced/quote-aged snapshots")
    bridge = (ROOT / "app/src/main/java/com/cryptoradar/app/domain/engine/AccountRiskBridge.kt").read_text(encoding="utf-8")
    if "referenceHold" not in bridge or "REFERENCE_WEIGHT_UNAVAILABLE" not in bridge:
        fail("risk bridge must hold on missing/incomplete S1+ reference weights")
    print("PASS local account trajectory (honest priced-equity semantics, unpriced endpoints, bounded local history, explicit reset, reference-weight hold)")


def check_apk(path: Path) -> None:
    if not path.is_file():
        fail(f"APK not found: {path}")
    archive_bytes = ARCHIVE.read_bytes()
    with zipfile.ZipFile(path) as zf:
        names = set(zf.namelist())
        if "assets/research_bundle.json" not in names:
            fail("APK is missing assets/research_bundle.json")
        if zf.read("assets/research_bundle.json") != archive_bytes:
            fail("APK embedded research_bundle.json differs from archive")
    digest = sha256_bytes(path.read_bytes())
    print(f"PASS APK {path.name}: {path.stat().st_size} bytes, sha256={digest}, embedded bundle identical")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", default="2.31")
    ap.add_argument("--code", type=int, default=21)
    ap.add_argument("--apk", default="")
    args = ap.parse_args()
    check_version(args.version, args.code)
    check_research()
    check_room()
    check_secrets()
    check_readonly_exchange_layer()
    check_account_ai_v2()
    check_account_history()
    if args.apk:
        check_apk(Path(args.apk))
    print("ALL RELEASE GATES PASSED")


if __name__ == "__main__":
    main()
