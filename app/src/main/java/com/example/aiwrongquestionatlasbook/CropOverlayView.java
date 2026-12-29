package com.example.aiwrongquestionatlasbook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 手动矩形裁剪的遮罩层：显示四角手柄，支持拖动框内移动、拖动四角缩放。
 *
 * <p>坐标与 {@link android.widget.ImageView} 的显示区域一致；Activity 负责把
 * 视图坐标反算回原图坐标。</p>
 */
public class CropOverlayView extends View {

    private static final int MODE_NONE = 0;
    private static final int MODE_MOVE = 1;
    private static final int MODE_TOP_LEFT = 2;
    private static final int MODE_TOP_RIGHT = 3;
    private static final int MODE_BOTTOM_LEFT = 4;
    private static final int MODE_BOTTOM_RIGHT = 5;

    private final RectF imageRect = new RectF();
    private final RectF cropRect = new RectF();

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float touchSlop;
    private final float minSize;
    private final float handleLength;

    private int mode = MODE_NONE;
    private float lastX;
    private float lastY;

    public CropOverlayView(Context context) {
        this(context, null);
    }

    public CropOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        touchSlop = 28f * density;
        // 48dp：整页试卷照片上也能只框出单独一道题
        minSize = 48f * density;
        handleLength = 18f * density;

        scrimPaint.setColor(0x99000000);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(0xFFFFFFFF);
        borderPaint.setStrokeWidth(1.5f * density);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setColor(0x55FFFFFF);
        gridPaint.setStrokeWidth(1f * density);
        handlePaint.setStyle(Paint.Style.STROKE);
        handlePaint.setColor(0xFFFFFFFF);
        handlePaint.setStrokeWidth(3f * density);
        handlePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    /** 由 Activity 在图片显示后调用，坐标相对当前 View。 */
    public void setImageRect(RectF rect) {
        imageRect.set(rect);
        float width = imageRect.width() * 0.82f;
        float height = imageRect.height() * 0.82f;
        float left = imageRect.centerX() - width / 2f;
        float top = imageRect.centerY() - height / 2f;
        cropRect.set(left, top, left + width, top + height);
        invalidate();
    }

    public RectF getCropRect() {
        return new RectF(cropRect);
    }

    public boolean hasImage() {
        return !imageRect.isEmpty();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (imageRect.isEmpty() || cropRect.isEmpty()) {
            return;
        }

        // 框外压暗
        canvas.drawRect(0, 0, getWidth(), cropRect.top, scrimPaint);
        canvas.drawRect(0, cropRect.bottom, getWidth(), getHeight(), scrimPaint);
        canvas.drawRect(0, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint);
        canvas.drawRect(cropRect.right, cropRect.top, getWidth(), cropRect.bottom, scrimPaint);

        // 边框
        canvas.drawRect(cropRect, borderPaint);

        // 三分构图辅助线
        float oneThirdX = cropRect.width() / 3f;
        float oneThirdY = cropRect.height() / 3f;
        for (int i = 1; i <= 2; i++) {
            float x = cropRect.left + oneThirdX * i;
            float y = cropRect.top + oneThirdY * i;
            canvas.drawLine(x, cropRect.top, x, cropRect.bottom, gridPaint);
            canvas.drawLine(cropRect.left, y, cropRect.right, y, gridPaint);
        }

        // 四角手柄
        drawCorner(canvas, cropRect.left, cropRect.top, 1, 1);
        drawCorner(canvas, cropRect.right, cropRect.top, -1, 1);
        drawCorner(canvas, cropRect.left, cropRect.bottom, 1, -1);
        drawCorner(canvas, cropRect.right, cropRect.bottom, -1, -1);
    }

    private void drawCorner(Canvas canvas, float x, float y, int dx, int dy) {
        canvas.drawLine(x, y, x + handleLength * dx, y, handlePaint);
        canvas.drawLine(x, y, x, y + handleLength * dy, handlePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!hasImage()) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mode = resolveMode(x, y);
                if (mode == MODE_NONE) {
                    return false;
                }
                lastX = x;
                lastY = y;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (mode == MODE_NONE) {
                    return false;
                }
                float dx = x - lastX;
                float dy = y - lastY;
                applyMove(dx, dy);
                lastX = x;
                lastY = y;
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mode = MODE_NONE;
                return true;

            default:
                return true;
        }
    }

    private int resolveMode(float x, float y) {
        if (near(x, y, cropRect.left, cropRect.top)) {
            return MODE_TOP_LEFT;
        }
        if (near(x, y, cropRect.right, cropRect.top)) {
            return MODE_TOP_RIGHT;
        }
        if (near(x, y, cropRect.left, cropRect.bottom)) {
            return MODE_BOTTOM_LEFT;
        }
        if (near(x, y, cropRect.right, cropRect.bottom)) {
            return MODE_BOTTOM_RIGHT;
        }
        if (cropRect.contains(x, y)) {
            return MODE_MOVE;
        }
        return MODE_NONE;
    }

    private boolean near(float x, float y, float cx, float cy) {
        return Math.abs(x - cx) <= touchSlop && Math.abs(y - cy) <= touchSlop;
    }

    private void applyMove(float dx, float dy) {
        switch (mode) {
            case MODE_MOVE: {
                float moveX = clamp(dx,
                        imageRect.left - cropRect.left,
                        imageRect.right - cropRect.right);
                float moveY = clamp(dy,
                        imageRect.top - cropRect.top,
                        imageRect.bottom - cropRect.bottom);
                cropRect.offset(moveX, moveY);
                break;
            }
            case MODE_TOP_LEFT: {
                cropRect.left = clamp(cropRect.left + dx,
                        imageRect.left, cropRect.right - minSize);
                cropRect.top = clamp(cropRect.top + dy,
                        imageRect.top, cropRect.bottom - minSize);
                break;
            }
            case MODE_TOP_RIGHT: {
                cropRect.right = clamp(cropRect.right + dx,
                        cropRect.left + minSize, imageRect.right);
                cropRect.top = clamp(cropRect.top + dy,
                        imageRect.top, cropRect.bottom - minSize);
                break;
            }
            case MODE_BOTTOM_LEFT: {
                cropRect.left = clamp(cropRect.left + dx,
                        imageRect.left, cropRect.right - minSize);
                cropRect.bottom = clamp(cropRect.bottom + dy,
                        cropRect.top + minSize, imageRect.bottom);
                break;
            }
            case MODE_BOTTOM_RIGHT: {
                cropRect.right = clamp(cropRect.right + dx,
                        cropRect.left + minSize, imageRect.right);
                cropRect.bottom = clamp(cropRect.bottom + dy,
                        cropRect.top + minSize, imageRect.bottom);
                break;
            }
            default:
                break;
        }
    }

    private static float clamp(float value, float min, float max) {
        if (min > max) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}