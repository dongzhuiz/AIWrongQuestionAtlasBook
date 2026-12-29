package com.example.aiwrongquestionatlasbook;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 手动矩形裁剪：显示原图 + 可拖拽遮罩，完成后把裁剪图保存到 files 目录，
 * 返回相对路径给调用方。
 */
public class CropPhotoActivity extends AppCompatActivity {

    public static final String EXTRA_IMAGE_PATH = "extra_crop_image_path";
    public static final String EXTRA_RESULT_PATH = "extra_crop_result_path";

    private ImageView imageView;
    private CropOverlayView overlay;
    private TextView btnDone;
    private File sourceFile;
    private Bitmap bitmap;
    private ExecutorService executor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_crop_photo);

        imageView = findViewById(R.id.iv_crop_source);
        overlay = findViewById(R.id.crop_overlay);
        btnDone = findViewById(R.id.btn_done_crop);
        executor = Executors.newSingleThreadExecutor();

        String path = getIntent().getStringExtra(EXTRA_IMAGE_PATH);
        sourceFile = path == null ? null : new File(path);
        if (sourceFile == null || !sourceFile.exists()) {
            Toast.makeText(this, "图片不存在，请重新选择", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        findViewById(R.id.btn_cancel_crop).setOnClickListener(v -> finish());
        btnDone.setOnClickListener(v -> cropAndFinish());

        executor.execute(() -> {
            try {
                Bitmap loaded = ImageStore.decodeOriented(sourceFile);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        loaded.recycle();
                        return;
                    }
                    bitmap = loaded;
                    imageView.setImageBitmap(bitmap);
                    imageView.post(this::syncImageRect);
                    btnDone.setEnabled(true);
                    btnDone.setAlpha(1f);
                });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    Toast.makeText(this, "图片读取失败：" + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                    finish();
                });
            }
        });
    }

    /** 把 ImageView 的实际显示区域换算成遮罩层坐标。 */
    private void syncImageRect() {
        Drawable drawable = imageView.getDrawable();
        if (drawable == null) {
            return;
        }
        RectF rect = new RectF(0, 0,
                drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());
        Matrix matrix = new Matrix(imageView.getImageMatrix());
        matrix.mapRect(rect);
        rect.offset(imageView.getLeft(), imageView.getTop());
        overlay.setImageRect(rect);
    }

    private void cropAndFinish() {
        if (bitmap == null || !overlay.hasImage()) {
            return;
        }

        RectF viewCrop = overlay.getCropRect();
        RectF bitmapCrop = new RectF(viewCrop);
        bitmapCrop.offset(-imageView.getLeft(), -imageView.getTop());

        Matrix inverse = new Matrix();
        if (!imageView.getImageMatrix().invert(inverse)) {
            return;
        }
        inverse.mapRect(bitmapCrop);

        int left = clamp(Math.round(bitmapCrop.left), 0, bitmap.getWidth() - 1);
        int top = clamp(Math.round(bitmapCrop.top), 0, bitmap.getHeight() - 1);
        int right = clamp(Math.round(bitmapCrop.right), 1, bitmap.getWidth());
        int bottom = clamp(Math.round(bitmapCrop.bottom), 1, bitmap.getHeight());
        int width = right - left;
        int height = bottom - top;
        if (width < 20 || height < 20) {
            Toast.makeText(this, "裁剪区域太小，请重新调整", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            Bitmap cropped = Bitmap.createBitmap(bitmap, left, top, width, height);
            String relative = ImageStore.saveCropped(this, cropped);
            if (cropped != bitmap) {
                cropped.recycle();
            }

            // 临时文件用完即删；正式图片在 files/question_images 下保留。
            if (sourceFile.getAbsolutePath().startsWith(
                    getCacheDir().getAbsolutePath() + File.separator)) {
                sourceFile.delete();
            }

            Intent data = new Intent();
            data.putExtra(EXTRA_RESULT_PATH, relative);
            setResult(RESULT_OK, data);
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "裁剪保存失败：" + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static int clamp(int value, int min, int max) {
        if (min > max) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}