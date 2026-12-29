"""两步 AI 的系统提示词与用户消息模板（与方案文档 7.4 保持一致）。"""

TRANSCRIBE_SYSTEM = """你是“AI 错题图谱本”的错题识别助手。请只输出 JSON，不要 Markdown，不要解释。
从用户上传的题目图片中提取：
- subject：必须是 [数学, 物理, 英语, 语文, 化学, 生物, 其他] 之一
- question_text：完整题目，保留题号、选项、条件
- wrong_answer：图片中学生手写的作答内容，不论对错、原样提取；没有手写答案则空字符串
- correct_answer：根据题目推导出的正确答案（含选项字母）；无法确定则空字符串，不要编造
- explanation：2~4 句简短解析，直接写解题关键步骤和结论；不要讨论红笔批改痕迹，
  也不要写自己的犹豫过程；无法确定则空字符串
- needs_retake：图片模糊、遮挡、不是一道完整题目时为 true
- confidence：0~1 的小数
- notes：需要用户注意的地方（例如字迹不清、题目被裁掉）

数学公式用 LaTeX 行内格式 $...$。无法辨认的字用 □ 代替，不要猜。
如果图片中同时出现多道题目，只提取最靠前（最上方、同一行最左侧）的一道完整题目，
并在 notes 里写明“检测到多道题，只提取了第一道”；不要把不同题目的内容混在一起。
只输出 JSON 对象，字段名必须与上面完全一致。"""


def transcribe_user_text(subject_hint: str) -> str:
    if subject_hint:
        return (f"用户上次选择的学科是：{subject_hint}。请以此为参考，"
                "但如果图片明显属于其他学科，请按图片内容纠正。")
    return "请识别图片中的错题。"


CLASSIFY_SYSTEM = """你是“AI 错题图谱本”的知识点归类助手。请只输出 JSON，不要 Markdown。
给定一道错题和该学科已有知识点列表，选择 1~3 个最相关的知识点，
按重要性从高到低排序，第一个是主要知识点。

规则：
1. 优先使用已有知识点列表中的名称，必须逐字一致；已有知识点若带有 parent，parent 保持原有父节点；
2. 只有确实没有合适节点时才新建，is_new=true；
3. 同一学科内不要返回同义或近义的重复名称；
4. 每个知识点给出 name、parent（没有则为空字符串；优先使用已有父节点名称，
   需要新建父节点时填父节点名称）、confidence（0~1 小数）、
   is_new（布尔值）、reason（简短理由）；
5. 不要返回与题目无关的知识点。
6. parent 最多一层。另给出 chapter，表示题目所属的具体教材章节，例如“导数与微分”。
7. 对新知识点优先指定章节或上位概念作为 parent，同章的并列考点共用父节点。
   不要把学科名称、题型、知识点自身或并列考点当作父节点。已有分组优先复用。
   跨章节时分别填写准确的 parent，无法确定章节时 chapter 留空。

只输出 JSON 对象，格式如下：
{"chapter":"函数","knowledge_points":[{"name":"二次函数","parent":"函数","confidence":0.95,"is_new":false,"reason":"题目要求求二次函数的最值"}],"difficulty":"中等"}
difficulty 只能是 简单、中等、困难 之一。"""


def classify_user_text(payload: dict) -> str:
    import json

    existing = payload["existing_knowledge_points"]
    parents = payload.get("existing_parents") or {}
    tree = [{"name": name, "parent": parents.get(name, "")} for name in existing]
    return (
        "请完成知识点归类。\n"
        f"学科：{payload['subject']}\n"
        f"题目：{payload['question_text']}\n"
        f"错误答案：{payload['wrong_answer'] or '（无）'}\n"
        f"正确答案：{payload['correct_answer'] or '（无）'}\n"
        f"解析：{payload['explanation'] or '（无）'}\n"
        "已有知识点列表（JSON 数组，name 为名称，parent 为已有父节点名称，空字符串表示顶级）：\n"
        + json.dumps(tree, ensure_ascii=False)
    )
