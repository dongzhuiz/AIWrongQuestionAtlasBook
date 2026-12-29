package com.example.aiwrongquestionatlasbook;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Random;

/**
 * 题目图片的落盘、读取、删除和方向校正。
 *
 * <p>数据库只存相对路径（question_images/xxx.jpg）；相机临时文件放在
 * cache/camera_temp，裁剪完成后保存到 files/question_images。</p>
 */
public final class ImageStore {

    public static final String DIR_IMAGES = "question_images";
    public static final String DIR_CAMERA_TEMP = "camera_temp";
    private static final String AUTHORITY_SUFFIX = ".fileprovider";
    private static final int SAVE_MAX_DIM = 1600;
    private static final int DECODE_MAX_DIM = 2048;

    private ImageStore() {
    }

    /** 相机输出文件（cache 目录，FileProvider 可授权给系统相机）。 */
    public static File createCameraTempFile(Context context) throws IOException {
        File dir = new File(context.getCacheDir(), DIR_CAMERA_TEMP);
        ensureDir(dir);
        return File.createTempFile("cam_", ".jpg", dir);
    }

    public static Uri uriFor(Context context, File file) {
        return FileProvider.getUriForFile(
                context, context.getPackageName() + AUTHORITY_SUFFIX, file);
    }

    /** 保存裁剪后的图片，返回相对路径。 */
    public static String saveCropped(Context context, Bitmap bitmap) throws IOException {
        Bitmap output = scaleDown(bitmap, SAVE_MAX_DIM);
        File dir = new File(context.getFilesDir(), DIR_IMAGES);
        ensureDir(dir);
        String name = "q_" + System.currentTimeMillis() + "_"
                + Math.abs(new Random().nextInt(9999)) + ".jpg";
        File file = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            if (!output.compress(Bitmap.CompressFormat.JPEG, 85, out)) {
                throw new IOException("compress failed");
            }
        } finally {
            if (output != bitmap) {
                output.recycle();
            }
        }
        return relativePath(context, file);
    }

    /** 数据库存相对路径；如果传进来的是绝对路径则原样返回。 */
    public static String relativePath(Context context, File file) {
        String base = context.getFilesDir().getAbsolutePath() + File.separator;
        String path = file.getAbsolutePath();
        if (path.startsWith(base)) {
            return path.substring(base.length());
        }
        return path;
    }

    /** 相对路径 → File；空路径返回 null。 */
    public static File resolve(Context context, String path) {
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        File file = new File(path);
        if (file.isAbsolute()) {
            return file;
        }
        return new File(context.getFilesDir(), path);
    }

    public static void delete(Context context, String path) {
        File file = resolve(context, path);
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    /** 读取图片并按 EXIF 方向旋转，最长边不超过 DECODE_MAX_DIM。 */
    public static Bitmap decodeOriented(File file) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("不是有效图片");
        }

        int sample = 1;
        int max = Math.max(bounds.outWidth, bounds.outHeight);
        while (max / sample > DECODE_MAX_DIM) {
            sample *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) {
            throw new IOException("图片解码失败");
        }

        int degrees = readOrientationDegrees(file);
        if (degrees == 0) {
            return bitmap;
        }
        Bitmap rotated = rotate(bitmap, degrees);
        if (rotated != bitmap) {
            bitmap.recycle();
        }
        return rotated;
    }

    /** 相册 Uri 复制到缓存临时文件，后续统一走文件路径。 */
    public static File copyUriToTemp(Context context, Uri uri) throws IOException {
        File file = createCameraTempFile(context);
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            if (in == null) {
                throw new IOException("无法读取相册图片");
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        }
        return file;
    }

    private static int readOrientationDegrees(File file) {
        try (InputStream in = new FileInputStream(file)) {
            ExifInterface exif = new ExifInterface(in);
            switch (exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (IOException e) {
            return 0;
        }
    }

    private static Bitmap rotate(Bitmap bitmap, int degrees) {
        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        return Bitmap.createBitmap(bitmap, 0, 0,
                bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private static Bitmap scaleDown(Bitmap bitmap, int maxDim) {
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max <= maxDim) {
            return bitmap;
        }
        float ratio = maxDim / (float) max;
        int width = Math.max(1, Math.round(bitmap.getWidth() * ratio));
        int height = Math.max(1, Math.round(bitmap.getHeight() * ratio));
        return Bitmap.createScaledBitmap(bitmap, width, height, true);
    }

    private static void ensureDir(File dir) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建目录");
        }
    }
}