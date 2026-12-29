"""请求校验与模型返回结果的规范化。

所有来自模型的内容都视为不可信输入：类型不对、超长、空数组、学科不在枚举内
都在这里统一纠正或拒绝，避免脏数据进入 App。
"""
from __future__ import annotations

from typing import Any

from pydantic import BaseModel, ConfigDict, Field

SUBJECTS = ("数学", "物理", "英语", "语文", "化学", "生物", "其他")

MAX_TEXT_LENGTH = 4000
MAX_KP_NAME_LENGTH = 20
MAX_KP_COUNT = 3
MAX_REASON_LENGTH = 200
MAX_NOTES_LENGTH = 500
MAX_EXISTING_KPS = 300
DIFFICULTIES = ("简单", "中等", "困难")


class ClassifyRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    subject: str = Field(default="")
    question_text: str = Field(default="")
    wrong_answer: str = Field(default="")
    correct_answer: str = Field(default="")
    explanation: str = Field(default="")
    existing_knowledge_points: list[str] = Field(default_factory=list)
    # 已有知识点 -> 父知识点名称（顶级节点为空字符串）；仅为让模型理解现有层级，可省略
    existing_parents: dict[str, str] = Field(default_factory=dict)


def validate_classify_request(req: ClassifyRequest) -> tuple[dict | None, str | None]:
    """校验 /classify 的请求体，返回（规范化后的 payload, 错误信息）。"""
    subject = req.subject.strip()
    if subject not in SUBJECTS:
        return None, "subject 必须是 " + "/".join(SUBJECTS) + " 之一"

    question_text = req.question_text.strip()
    if not question_text:
        return None, "question_text 不能为空"

    fields = {
        "question_text": question_text,
        "wrong_answer": (req.wrong_answer or "").strip(),
        "correct_answer": (req.correct_answer or "").strip(),
        "explanation": (req.explanation or "").strip(),
    }
    for label, value in fields.items():
        if len(value) > MAX_TEXT_LENGTH:
            return None, f"{label} 超过 {MAX_TEXT_LENGTH} 字"

    existing: list[str] = []
    seen: set[str] = set()
    for name in req.existing_knowledge_points:
        cleaned = (name or "").strip()
        if not cleaned or cleaned in seen:
            continue
        seen.add(cleaned)
        existing.append(cleaned)
        if len(existing) >= MAX_EXISTING_KPS:
            break

    # 只保留属于已有列表的父节点关系；父节点本身也必须在已有列表里
    existing_set = set(existing)
    existing_parents: dict[str, str] = {}
    for raw_name, raw_parent in (req.existing_parents or {}).items():
        name = (raw_name or "").strip()
        parent = (raw_parent or "").strip()
        if name in existing_set and parent and parent != name and parent in existing_set:
            existing_parents[name] = parent[:MAX_KP_NAME_LENGTH]

    return {
        "subject": subject,
        **fields,
        "existing_knowledge_points": existing,
        "existing_parents": existing_parents,
    }, None


def _to_float(value: Any) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return 0.0


def _clamp01(value: float) -> float:
    if value != value:  # NaN
        return 0.0
    return max(0.0, min(1.0, value))


def _to_bool(value: Any) -> bool:
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        return value.strip().lower() in ("true", "1", "yes", "是")
    return bool(value)


def _text(value: Any, limit: int | None = None) -> str:
    if value is None:
        return ""
    if not isinstance(value, str):
        value = str(value)
    value = value.strip()
    return value[:limit] if limit is not None else value


def normalize_transcribe(raw: dict) -> dict:
    """校验并规范化 /transcribe 的模型输出；不合法时抛 ValueError 触发重试。"""
    if not isinstance(raw, dict):
        raise ValueError("返回值不是 JSON 对象")

    question_text = _text(raw.get("question_text"), MAX_TEXT_LENGTH)
    needs_retake = _to_bool(raw.get("needs_retake", False))
    # 图片不是一道题时允许题目为空，但必须明确 needs_retake=true
    if not question_text and not needs_retake:
        raise ValueError("question_text 为空且 needs_retake 不为 true")

    subject = _text(raw.get("subject"))
    if subject not in SUBJECTS:
        subject = "其他"

    return {
        "subject": subject,
        "question_text": question_text,
        "wrong_answer": _text(raw.get("wrong_answer"), MAX_TEXT_LENGTH),
        "correct_answer": _text(raw.get("correct_answer"), MAX_TEXT_LENGTH),
        "explanation": _text(raw.get("explanation"), MAX_TEXT_LENGTH),
        "needs_retake": needs_retake,
        "confidence": round(_clamp01(_to_float(raw.get("confidence", 0.0))), 4),
        "notes": _text(raw.get("notes"), MAX_NOTES_LENGTH),
    }


def normalize_classify(raw: dict, existing_knowledge_points: list[str],
                       existing_parents: dict[str, str] | None = None,
                       subject: str = "") -> dict:
    """校验并规范化 /classify 的模型输出；不合法时抛 ValueError 触发重试。"""
    if not isinstance(raw, dict):
        raise ValueError("返回值不是 JSON 对象")

    items = raw.get("knowledge_points")
    if not isinstance(items, list) or not items:
        raise ValueError("knowledge_points 必须是非空数组")

    existing = set(existing_knowledge_points)
    normalized: list[dict] = []
    seen: set[str] = set()
    for item in items:
        if not isinstance(item, dict):
            raise ValueError("knowledge_points 的元素必须是对象")
        name = _text(item.get("name"), MAX_KP_NAME_LENGTH)
        if not name or name in seen:
            continue
        seen.add(name)
        parent = _text(item.get("parent"), MAX_KP_NAME_LENGTH)
        if parent == name:
            parent = ""
        normalized.append({
            "name": name,
            "parent": parent,
            "confidence": round(_clamp01(_to_float(item.get("confidence", 0.0))), 4),
            # 是否新建以已有列表为准，不完全相信模型自己的判断
            "is_new": name not in existing,
            "reason": _text(item.get("reason"), MAX_REASON_LENGTH),
        })
        if len(normalized) >= MAX_KP_COUNT:
            break

    if not normalized:
        raise ValueError("没有可用的知识点建议")

    # 现有分组优先。模型提出的父节点若已有上级，统一归到顶级。
    parents = existing_parents or {}
    roots = set(parents.values())
    chapter = _text(raw.get("chapter"), MAX_KP_NAME_LENGTH)
    proposed = {item["name"]: item["parent"] for item in normalized}
    for item in normalized:
        name = item["name"]
        if name in parents:
            item["parent"] = parents[name]
            continue
        parent = item["parent"] or (chapter if item["is_new"] else "")
        parent = parents.get(parent, parent)
        if name in roots or parent in (subject, name) or parent in parents:
            parent = ""
        elif proposed.get(parent) and parent not in roots:
            # 避免两个建议互相引用，或将另一个子节点作为父节点。
            parent = ""
        item["parent"] = parent
    referenced = {item["parent"] for item in normalized if item["parent"]}
    for item in normalized:
        if item["name"] in referenced:
            item["parent"] = ""

    difficulty = _text(raw.get("difficulty"))
    if difficulty not in DIFFICULTIES:
        difficulty = ""

    return {"knowledge_points": normalized, "difficulty": difficulty}
