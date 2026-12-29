"""集中读取环境变量配置。

启动时把 server/.env 里的 KEY=VALUE 读进 os.environ（已存在的环境变量优先），
业务代码只通过 get_settings() 取值。API Key 只存在于代理的环境变量里，
不会进入 APK，也不会写进日志。
"""
from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

SERVER_DIR = Path(__file__).resolve().parent
ENV_FILE = SERVER_DIR / ".env"


def load_dotenv(path: Path = ENV_FILE) -> None:
    """把 .env 中的 KEY=VALUE 写入 os.environ；已有非空环境变量优先，空值视为未设置。"""
    if not path.exists():
        return
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        # 空值不写入，这样先启动代理、后补 .env 也能在下次请求时生效
        if key and value and not os.environ.get(key):
            os.environ[key] = value


def _float(name: str, default: float) -> float:
    try:
        return float(os.environ.get(name, default))
    except (TypeError, ValueError):
        return default


def _int(name: str, default: int) -> int:
    try:
        return int(os.environ.get(name, default))
    except (TypeError, ValueError):
        return default


@dataclass(frozen=True)
class Settings:
    dashscope_api_key: str
    dashscope_base_url: str
    app_token: str
    transcribe_model: str
    classify_model: str
    transcribe_timeout: float
    classify_timeout: float
    rate_limit_per_hour: int
    max_image_bytes: int
    use_json_mode: bool

    @property
    def ai_configured(self) -> bool:
        return bool(self.dashscope_api_key.strip())


def get_settings() -> Settings:
    load_dotenv()
    return Settings(
        dashscope_api_key=os.environ.get("DASHSCOPE_API_KEY", "").strip(),
        dashscope_base_url=os.environ.get(
            "DASHSCOPE_BASE_URL",
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
        ).strip(),
        app_token=os.environ.get("APP_TOKEN", "").strip(),
        transcribe_model=os.environ.get(
            "TRANSCRIBE_MODEL", "qwen3-vl-plus").strip(),
        classify_model=os.environ.get(
            "CLASSIFY_MODEL", "qwen-plus-latest").strip(),
        transcribe_timeout=_float("TRANSCRIBE_TIMEOUT", 60.0),
        classify_timeout=_float("CLASSIFY_TIMEOUT", 30.0),
        rate_limit_per_hour=_int("RATE_LIMIT_PER_HOUR", 30),
        max_image_bytes=_int("MAX_IMAGE_BYTES", 8 * 1024 * 1024),
        use_json_mode=os.environ.get("USE_JSON_MODE", "true").strip().lower()
        not in ("0", "false", "no"),
    )
