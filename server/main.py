"""《AI 错题图谱本》本地 AI 代理（FastAPI）。

只做三件事：鉴权/限流、调用通义千问、校验并规范化 JSON。
图片只在内存中处理，不落盘、不写日志；日志只记录 request_id、耗时、token 用量和错误码。

启动：  uvicorn main:app --host 0.0.0.0 --port 8000
接口：  GET/POST /health、POST /transcribe、POST /classify
"""
from __future__ import annotations

import logging
import secrets
import sys
import time
import uuid
from collections import defaultdict, deque

from fastapi import FastAPI, File, Form, Header, Request, UploadFile
from fastapi.concurrency import run_in_threadpool
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

import qwen_client
import schemas
from config import get_settings, load_dotenv

# Windows 控制台默认可能是 GBK，日志里出现生僻符号时不至于抛 UnicodeEncodeError
for _stream in (sys.stdout, sys.stderr):
    try:
        _stream.reconfigure(errors="backslashreplace")
    except (AttributeError, ValueError):
        pass

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("ai_proxy")

app = FastAPI(
    title="AI Wrong Question Atlas Book Proxy",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)

# 进程内的限流窗口：client host -> 最近一小时的请求时间戳
_request_window: dict[str, deque] = defaultdict(deque)


class ApiError(Exception):
    """带统一错误码的接口错误。"""

    def __init__(self, code: str, message: str, status_code: int):
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


# ---------------- 统一响应包 ----------------


def _new_request_id() -> str:
    return "req_" + uuid.uuid4().hex[:16]


def _ok(data, request_id: str) -> dict:
    return {"ok": True, "data": data, "error": None, "request_id": request_id}


def _fail(code: str, message: str, request_id: str, status_code: int) -> JSONResponse:
    return JSONResponse(status_code=status_code, content={
        "ok": False,
        "data": None,
        "error": {"code": code, "message": message},
        "request_id": request_id,
    })


def _request_id(request: Request) -> str:
    rid = getattr(request.state, "request_id", None)
    if not rid:
        rid = _new_request_id()
        request.state.request_id = rid
    return rid


# ---------------- 中间件与异常处理 ----------------


@app.middleware("http")
async def request_context(request: Request, call_next):
    request.state.request_id = _new_request_id()
    started = time.perf_counter()
    response = await call_next(request)
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    response.headers["X-Request-Id"] = request.state.request_id
    # 只记录元数据，不记录图片、题目或答案内容
    logger.info(
        "request_id=%s path=%s status=%s elapsed_ms=%s model=%s "
        "prompt_tokens=%s completion_tokens=%s error_code=%s",
        request.state.request_id,
        request.url.path,
        response.status_code,
        elapsed_ms,
        getattr(request.state, "model", "-"),
        getattr(request.state, "prompt_tokens", 0),
        getattr(request.state, "completion_tokens", 0),
        getattr(request.state, "error_code", "-"),
    )
    return response


@app.exception_handler(ApiError)
async def handle_api_error(request: Request, exc: ApiError):
    request.state.error_code = exc.code
    return _fail(exc.code, exc.message, _request_id(request), exc.status_code)


@app.exception_handler(RequestValidationError)
async def handle_validation_error(request: Request, exc: RequestValidationError):
    request.state.error_code = "INVALID_REQUEST"
    return _fail("INVALID_REQUEST", "请求参数不合法", _request_id(request), 400)


@app.exception_handler(StarletteHTTPException)
async def handle_http_error(request: Request, exc: StarletteHTTPException):
    code = "NOT_FOUND" if exc.status_code == 404 else "HTTP_ERROR"
    request.state.error_code = code
    message = "接口不存在" if exc.status_code == 404 else str(exc.detail)
    return _fail(code, message, _request_id(request), exc.status_code)


@app.exception_handler(Exception)
async def handle_unexpected_error(request: Request, exc: Exception):
    request.state.error_code = "INTERNAL_ERROR"
    logger.exception("request_id=%s unhandled error", _request_id(request))
    return _fail("INTERNAL_ERROR", "代理内部错误，请稍后重试",
                 _request_id(request), 500)


# ---------------- 鉴权与限流 ----------------


def _authorize(request: Request, x_app_token: str | None):
    """校验 X-App-Token，并按来源地址做每小时限流。返回 Settings。"""
    settings = get_settings()
    if not settings.app_token:
        raise ApiError("SERVER_MISCONFIGURED", "代理未配置 APP_TOKEN", 500)
    if not x_app_token or not secrets.compare_digest(x_app_token, settings.app_token):
        raise ApiError("UNAUTHORIZED", "App Token 无效", 401)

    if settings.rate_limit_per_hour > 0:
        key = request.client.host if request.client else "unknown"
        now = time.time()
        window = _request_window[key]
        while window and now - window[0] > 3600:
            window.popleft()
        if len(window) >= settings.rate_limit_per_hour:
            raise ApiError("RATE_LIMITED", "请求过于频繁，请稍后再试", 429)
        window.append(now)
    return settings


def _sniff_image_mime(data: bytes) -> str | None:
    """只按文件头判断 JPEG/PNG，不信任客户端传来的 Content-Type。"""
    if len(data) >= 3 and data[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if len(data) >= 8 and data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    return None


# ---------------- 接口 ----------------


@app.get("/health")
@app.post("/health")
async def health(request: Request):
    settings = get_settings()
    return _ok({
        "status": "ok",
        "ai_configured": settings.ai_configured,
        "transcribe_model": settings.transcribe_model,
        "classify_model": settings.classify_model,
    }, _request_id(request))


@app.post("/transcribe")
async def transcribe(
    request: Request,
    image: UploadFile = File(...),
    subject_hint: str = Form(""),
    x_app_token: str | None = Header(default=None, alias="X-App-Token"),
):
    settings = _authorize(request, x_app_token)

    data = await image.read(settings.max_image_bytes + 1)
    await image.close()
    if not data:
        raise ApiError("INVALID_REQUEST", "缺少图片文件", 400)
    if len(data) > settings.max_image_bytes:
        raise ApiError("IMAGE_TOO_LARGE", "图片超过 8MB，请裁剪后重试", 413)
    mime = _sniff_image_mime(data)
    if mime is None:
        raise ApiError("UNSUPPORTED_MEDIA_TYPE", "只支持 JPEG 或 PNG 图片", 415)
    if not settings.ai_configured:
        raise ApiError("AI_NOT_CONFIGURED", "代理未配置 DASHSCOPE_API_KEY", 503)

    try:
        result = await run_in_threadpool(
            qwen_client.transcribe, settings, data, mime, (subject_hint or "").strip())
    except qwen_client.UpstreamError as exc:
        raise ApiError(exc.code, exc.message, exc.status_code) from None

    request.state.model = result.model
    request.state.prompt_tokens = result.prompt_tokens
    request.state.completion_tokens = result.completion_tokens
    return _ok(result.data, _request_id(request))


@app.post("/classify")
async def classify(
    payload: schemas.ClassifyRequest,
    request: Request,
    x_app_token: str | None = Header(default=None, alias="X-App-Token"),
):
    settings = _authorize(request, x_app_token)

    normalized, error = schemas.validate_classify_request(payload)
    if error:
        raise ApiError("INVALID_REQUEST", error, 400)
    if not settings.ai_configured:
        raise ApiError("AI_NOT_CONFIGURED", "代理未配置 DASHSCOPE_API_KEY", 503)

    try:
        result = await run_in_threadpool(qwen_client.classify, settings, normalized)
    except qwen_client.UpstreamError as exc:
        raise ApiError(exc.code, exc.message, exc.status_code) from None

    request.state.model = result.model
    request.state.prompt_tokens = result.prompt_tokens
    request.state.completion_tokens = result.completion_tokens
    return _ok(result.data, _request_id(request))


if __name__ == "__main__":
    import os

    import uvicorn

    load_dotenv()
    uvicorn.run("main:app", host="0.0.0.0", port=int(os.environ.get("PORT", "8000")))
