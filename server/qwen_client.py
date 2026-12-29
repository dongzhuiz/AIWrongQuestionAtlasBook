"""通义千问（DashScope OpenAI 兼容模式）调用：图片识别与文字归类。

- 图片只在内存中做 base64 编码后发给模型，不落盘、不记日志。
- 模型返回的文本先解析 JSON，再交给 schemas 校验；不合法就把错误追加给模型重试一次。
- 所有上游异常统一映射成 UpstreamError(code, message, status_code)。
"""
from __future__ import annotations

import base64
import json
import re
from dataclasses import dataclass

from openai import APIConnectionError, APIStatusError, APITimeoutError, OpenAI

import prompts
import schemas
from config import Settings


class UpstreamError(Exception):
    """代理内部错误：错误码、给用户看的文案和 HTTP 状态码。"""

    def __init__(self, code: str, message: str, status_code: int = 502):
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


@dataclass
class ModelResult:
    data: dict
    model: str
    prompt_tokens: int = 0
    completion_tokens: int = 0


FENCE_RE = re.compile(r"^```(?:json)?\s*(.*?)\s*```$", re.DOTALL | re.IGNORECASE)


def parse_json_object(text: str) -> dict:
    """从模型输出中取出 JSON 对象；兼容 Markdown 代码围栏和前后多余文字。"""
    if not text or not text.strip():
        raise ValueError("模型返回为空")
    candidate = text.strip()
    match = FENCE_RE.match(candidate)
    if match:
        candidate = match.group(1).strip()
    try:
        value = json.loads(candidate)
    except json.JSONDecodeError:
        start = candidate.find("{")
        end = candidate.rfind("}")
        if start < 0 or end <= start:
            raise ValueError("模型返回中找不到 JSON 对象") from None
        try:
            value = json.loads(candidate[start:end + 1])
        except json.JSONDecodeError as exc:
            raise ValueError("JSON 解析失败：" + exc.msg) from None
    if not isinstance(value, dict):
        raise ValueError("模型返回的不是 JSON 对象")
    return value


def _map_status_error(exc: APIStatusError) -> UpstreamError:
    status = exc.status_code
    if status in (401, 403):
        return UpstreamError(
            "UPSTREAM_AUTH",
            "模型服务鉴权失败，请检查代理的 DASHSCOPE_API_KEY", 502)
    if status == 429:
        return UpstreamError(
            "UPSTREAM_RATE_LIMITED", "模型服务繁忙，请稍后重试", 429)
    if status == 400:
        detail = (getattr(exc, "message", "") or "").strip()[:200]
        return UpstreamError(
            "UPSTREAM_BAD_REQUEST", "模型请求被拒绝：" + (detail or "参数无效"), 502)
    if status >= 500:
        return UpstreamError("UPSTREAM_ERROR", "模型服务异常，请重试", 502)
    return UpstreamError("UPSTREAM_ERROR", f"模型服务返回错误（{status}）", 502)


def _create_completion(client: OpenAI, model: str, messages: list,
                       temperature: float, use_json_mode: bool):
    """调用 chat.completions；模型不支持 JSON mode 时自动退回 prompt 约束。"""
    attempts = [True, False] if use_json_mode else [False]
    for index, json_mode in enumerate(attempts):
        kwargs = {"model": model, "messages": messages, "temperature": temperature}
        if json_mode:
            kwargs["response_format"] = {"type": "json_object"}
        try:
            return client.chat.completions.create(**kwargs)
        except APIStatusError as exc:
            if json_mode and index == 0 and exc.status_code == 400:
                continue  # 该模型不支持 JSON mode，退回 prompt + 校验
            raise _map_status_error(exc) from None
        except APITimeoutError:
            raise UpstreamError("UPSTREAM_TIMEOUT", "模型响应超时，请重试", 504) from None
        except APIConnectionError:
            raise UpstreamError(
                "UPSTREAM_UNAVAILABLE", "无法连接模型服务，请检查代理网络", 502) from None


def _call_json(client: OpenAI, model: str, messages: list, temperature: float,
               use_json_mode: bool, normalizer):
    """调用模型并校验 JSON；失败时把错误追加给模型重试一次。"""
    conversation = list(messages)
    last_error = ""
    for _ in range(2):
        completion = _create_completion(
            client, model, conversation, temperature, use_json_mode)
        content = ""
        if completion.choices:
            content = completion.choices[0].message.content or ""
        try:
            raw = parse_json_object(content)
            data = normalizer(raw)
            usage = getattr(completion, "usage", None)
            return ModelResult(
                data=data,
                model=getattr(completion, "model", "") or model,
                prompt_tokens=int(getattr(usage, "prompt_tokens", 0) or 0),
                completion_tokens=int(getattr(usage, "completion_tokens", 0) or 0),
            )
        except ValueError as exc:
            last_error = str(exc)
            conversation = list(messages) + [
                {"role": "assistant", "content": content},
                {"role": "user", "content": (
                    f"上次输出不符合要求：{last_error}。"
                    "请重新只输出一个符合格式要求的 JSON 对象。")},
            ]
    raise UpstreamError(
        "INVALID_MODEL_JSON", "模型返回格式不合法，请重试或手动填写", 502)


def _client(settings: Settings, timeout: float) -> OpenAI:
    return OpenAI(
        api_key=settings.dashscope_api_key,
        base_url=settings.dashscope_base_url,
        timeout=timeout,
        max_retries=0,
    )


def transcribe(settings: Settings, image_bytes: bytes, mime: str,
               subject_hint: str) -> ModelResult:
    """第一步：图片 → 题目/答案/解析。"""
    encoded = base64.b64encode(image_bytes).decode("ascii")
    hint = subject_hint if subject_hint in schemas.SUBJECTS else ""
    messages = [
        {"role": "system", "content": prompts.TRANSCRIBE_SYSTEM},
        {"role": "user", "content": [
            {"type": "image_url",
             "image_url": {"url": f"data:{mime};base64,{encoded}"}},
            {"type": "text", "text": prompts.transcribe_user_text(hint)},
        ]},
    ]
    result = _call_json(
        _client(settings, settings.transcribe_timeout),
        settings.transcribe_model,
        messages,
        0.1,
        settings.use_json_mode,
        schemas.normalize_transcribe,
    )
    result.data["model"] = result.model
    return result


def classify(settings: Settings, payload: dict) -> ModelResult:
    """第二步：确认后的文字 + 已有知识点 → 1~3 个知识点建议。"""
    messages = [
        {"role": "system", "content": prompts.CLASSIFY_SYSTEM},
        {"role": "user", "content": prompts.classify_user_text(payload)},
    ]
    existing = payload["existing_knowledge_points"]
    result = _call_json(
        _client(settings, settings.classify_timeout),
        settings.classify_model,
        messages,
        0.0,
        settings.use_json_mode,
        lambda raw: schemas.normalize_classify(
            raw, existing, payload.get("existing_parents"), payload["subject"]),
    )
    result.data["model"] = result.model
    return result
