package com.example.aiwrongquestionatlasbook;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.widget.EditText;
import android.widget.TextView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ru.noties.jlatexmath.JLatexMathDrawable;

/** 仅改变显示，复制、编辑、保存时保留原始公式。 */
final class FormulaText {
    private static final Pattern MATH = Pattern.compile(
            "(?<!\\\\)\\$\\$(.+?)\\$\\$|(?<!\\\\)\\$([^$\\n]+?)\\$"
                    + "|\\\\\\((.+?)\\\\\\)|\\\\\\[(.+?)\\\\\\]", Pattern.DOTALL);
    private static final Pattern UNSAFE = Pattern.compile(
            "\\\\(?:def|newcommand|renewcommand|includegraphics|input|dynamic|newenvironment)\\b");

    private FormulaText() {}

    static void display(TextView view, String source) {
        view.setText(source, TextView.BufferType.SPANNABLE);
        preview(view);
    }

    static void editable(EditText view) {
        view.setOnFocusChangeListener((v, focused) -> {
            if (focused) {
                clear(view.getText());
            } else {
                preview(view);
            }
        });
        preview(view);
    }

    static void preview(TextView view) {
        CharSequence source = view.getText();
        if (source == null || !MATH.matcher(source).find()) {
            return;
        }
        view.post(() -> {
            if (source != view.getText() || (view instanceof EditText && view.hasFocus())) {
                return;
            }
            int width = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
            if (width <= 0 || !(source instanceof Spannable)) {
                return;
            }
            Spannable text = (Spannable) source;
            clear(text);
            Matcher matcher = MATH.matcher(text);
            while (matcher.find()) {
                String formula = null;
                for (int i = 1; i <= matcher.groupCount(); i++) {
                    if (matcher.group(i) != null) {
                        formula = matcher.group(i).trim();
                        break;
                    }
                }
                if (formula == null || formula.isEmpty() || formula.length() > 800
                        || UNSAFE.matcher(formula).find()) {
                    continue;
                }
                try {
                    Drawable math = JLatexMathDrawable.builder(formula)
                            .textSize(view.getTextSize()).color(view.getCurrentTextColor()).build();
                    int w = math.getIntrinsicWidth();
                    int h = math.getIntrinsicHeight();
                    if (w > width) {
                        math.setBounds(0, 0, width, Math.round(h * (float) width / w));
                    }
                    text.setSpan(new FormulaSpan(math),
                            matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } catch (RuntimeException | StackOverflowError malformed) {
                    // 单条公式无法解析时保留可读、可编辑的原文。
                }
            }
        });
    }

    /** 将分式、积分的中线对齐正文中心，按上下伸出量为整行留空间。 */
    private static final class FormulaSpan extends ImageSpan {
        FormulaSpan(Drawable drawable) {
            super(drawable);
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end,
                           Paint.FontMetricsInt metrics) {
            Drawable formula = getDrawable();
            if (metrics != null) {
                paint.getFontMetricsInt(metrics);
                int height = formula.getBounds().height();
                int top = (metrics.ascent + metrics.descent - height) / 2;
                metrics.ascent = Math.min(metrics.ascent, top);
                metrics.descent = Math.max(metrics.descent, top + height);
                metrics.top = Math.min(metrics.top, metrics.ascent);
                metrics.bottom = Math.max(metrics.bottom, metrics.descent);
            }
            return formula.getBounds().width();
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int baseline, int bottom, Paint paint) {
            Drawable formula = getDrawable();
            float offset = (paint.ascent() + paint.descent() - formula.getBounds().height()) / 2;
            int checkpoint = canvas.save();
            canvas.translate(x, baseline + offset);
            formula.draw(canvas);
            canvas.restoreToCount(checkpoint);
        }
    }

    private static void clear(Spannable text) {
        for (FormulaSpan span : text.getSpans(0, text.length(), FormulaSpan.class)) {
            text.removeSpan(span);
        }
    }
}
