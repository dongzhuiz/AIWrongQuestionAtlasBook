package com.example.aiwrongquestionatlasbook;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GestureDetectorCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

/**
 * 主界面：iOS 风格的大标题页面 + 底部半透明悬浮标签栏。
 * 首页 / 错题本 / 设置三个模块由 Fragment 承载。
 */
public class MainActivity extends AppCompatActivity {

    /** 通知权限请求码。 */
    private static final int REQUEST_CODE_POST_NOTIFICATIONS = 1001;

    /** 底部导航的三个页签。 */
    private static final int TAB_HOME = 0;
    private static final int TAB_WRONG_BOOK = 1;
    private static final int TAB_SETTINGS = 2;

    /** Fragment 的 tag，便于调试与状态恢复。 */
    private static final String TAG_HOME = "home";
    private static final String TAG_WRONG_BOOK = "wrong_book";
    private static final String TAG_SETTINGS = "settings";

    private static final String STATE_SELECTED_TAB = "state_selected_tab";

    /** 页签切换动画：无 / 新页面从左侧进入 / 从右侧进入 / 放大进入。 */
    private static final int TAB_ANIM_NONE = 0;
    private static final int TAB_ANIM_FROM_LEFT = 1;
    private static final int TAB_ANIM_FROM_RIGHT = 2;
    private static final int TAB_ANIM_ZOOM = 3;

    /** 左右滑动切页手势的触发阈值。 */
    private static final int SWIPE_MIN_DISTANCE_DP = 72;
    private static final int SWIPE_MIN_VELOCITY_DP = 300;

    private View navHome;
    private View navWrong;
    private View navSettings;

    private HomeFragment homeFragment;
    private WrongBookFragment wrongBookFragment;
    private SettingsFragment settingsFragment;

    private GestureDetectorCompat gestureDetector;
    private int swipeMinDistancePx;
    private int swipeMinVelocityPx;

    /** 当前选中的页签，-1 表示尚未加载任何 Fragment。 */
    private int selectedTab = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        navHome = findViewById(R.id.nav_home);
        navWrong = findViewById(R.id.nav_wrong);
        navSettings = findViewById(R.id.nav_settings);

        // 实例化三个模块
        homeFragment = new HomeFragment();
        wrongBookFragment = new WrongBookFragment();
        settingsFragment = new SettingsFragment();

        // 底部导航点击事件
        navHome.setOnClickListener(v -> selectTab(TAB_HOME));
        navWrong.setOnClickListener(v -> selectTab(TAB_WRONG_BOOK));
        navSettings.setOnClickListener(v -> selectTab(TAB_SETTINGS));

        // 左右滑动切换页签
        setupSwipeGesture();

        if (savedInstanceState == null) {
            // 首次进入默认加载首页
            selectTab(TAB_HOME);
        } else {
            // 屏幕旋转等重建场景：FragmentManager 已自动恢复 Fragment，
            // 这里只需恢复底部导航的选中状态，避免重复添加 Fragment。
            selectedTab = savedInstanceState.getInt(STATE_SELECTED_TAB, TAB_HOME);
            updateNavSelection();
        }

        // ---- 首次启动引导：看完引导后再申请通知权限，避免两个弹窗叠在一起 ----
        if (savedInstanceState == null) {
            if (!new AppPreferences(this).hasSeenGuide()) {
                OnboardingDialog.show(this, this::requestNotificationPermissionIfNeeded);
            } else {
                requestNotificationPermissionIfNeeded();
            }
        }
    }

    /** Android 13+ 首次使用学习提醒前申请通知权限。 */
    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_CODE_POST_NOTIFICATIONS);
        }
    }

    /**
     * 切换底部导航对应的 Fragment。
     * 使用 replace() 保证容器内始终只有一个 Fragment，切换时干净替换。
     */
    private void selectTab(int tab) {
        int animation = TAB_ANIM_NONE;
        if (selectedTab != -1 && tab != selectedTab) {
            // 点击靠右的页签时，新页面从右侧进入；反之从左侧进入
            animation = tab > selectedTab ? TAB_ANIM_FROM_RIGHT : TAB_ANIM_FROM_LEFT;
        }
        performTabSwitch(tab, animation);
    }

    /**
     * 执行真正的 Fragment 切换。
     *
     * @param animation TAB_ANIM_* 常量，决定新页面从哪一侧进入
     */
    private void performTabSwitch(int tab, int animation) {
        if (tab == selectedTab) {
            return;
        }

        Fragment target;
        String tag;
        switch (tab) {
            case TAB_WRONG_BOOK:
                target = wrongBookFragment;
                tag = TAG_WRONG_BOOK;
                break;
            case TAB_SETTINGS:
                target = settingsFragment;
                tag = TAG_SETTINGS;
                break;
            case TAB_HOME:
            default:
                target = homeFragment;
                tag = TAG_HOME;
                break;
        }

        FragmentTransaction transaction = getSupportFragmentManager()
                .beginTransaction()
                .setReorderingAllowed(true);

        switch (animation) {
            case TAB_ANIM_FROM_LEFT:
                transaction.setCustomAnimations(
                        R.anim.fragment_slide_in_left, R.anim.fragment_slide_out_right);
                break;
            case TAB_ANIM_FROM_RIGHT:
                transaction.setCustomAnimations(
                        R.anim.fragment_slide_in_right, R.anim.fragment_slide_out_left);
                break;
            case TAB_ANIM_ZOOM:
                transaction.setCustomAnimations(
                        R.anim.fragment_zoom_in, R.anim.fragment_fade_out);
                break;
            case TAB_ANIM_NONE:
            default:
                break;
        }

        transaction.replace(R.id.fragment_container, target, tag).commit();

        selectedTab = tab;
        updateNavSelection();
    }

    /**
     * 供 HomeFragment 调用：首页数据卡片放大后，以缩放转场打开错题本页。
     */
    public void openWrongBookFromHome() {
        performTabSwitch(TAB_WRONG_BOOK, TAB_ANIM_ZOOM);
    }

    /** 初始化左右滑动切页手势的阈值与监听器。 */
    private void setupSwipeGesture() {
        float density = getResources().getDisplayMetrics().density;
        swipeMinDistancePx = (int) (SWIPE_MIN_DISTANCE_DP * density);
        swipeMinVelocityPx = (int) (SWIPE_MIN_VELOCITY_DP * density);
        gestureDetector = new GestureDetectorCompat(this, new SwipeGestureListener());
    }

    /**
     * Activity 先于子 View 收到触摸事件，在这里只“旁听”手势而不消费事件，
     * 因此按钮点击、RecyclerView 纵向滚动等原有交互不受影响。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gestureDetector != null) {
            gestureDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    /** 左右滑动切换页签：左滑到下一个页签，右滑回上一个页签。 */
    private class SwipeGestureListener extends GestureDetector.SimpleOnGestureListener {

        @Override
        public boolean onDown(@NonNull MotionEvent e) {
            return true;
        }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2,
                               float velocityX, float velocityY) {
            if (e1 == null || e2 == null) {
                return false;
            }

            float dx = e2.getX() - e1.getX();
            float dy = e2.getY() - e1.getY();

            // 距离、角度、速度三个条件都满足才算有效横滑
            if (Math.abs(dx) < swipeMinDistancePx
                    || Math.abs(dx) < Math.abs(dy) * 1.5f
                    || Math.abs(velocityX) < swipeMinVelocityPx) {
                return false;
            }
            if (selectedTab < 0) {
                return false;
            }

            if (dx < 0) {
                // 左滑：下一个页签（首页 → 错题本 → 设置），新页面从右侧滑入
                if (selectedTab < TAB_SETTINGS) {
                    performTabSwitch(selectedTab + 1, TAB_ANIM_FROM_RIGHT);
                }
            } else {
                // 右滑：上一个页签（设置 → 错题本 → 首页），新页面从左侧滑入
                if (selectedTab > TAB_HOME) {
                    performTabSwitch(selectedTab - 1, TAB_ANIM_FROM_LEFT);
                }
            }
            return true;
        }
    }

    /** 更新底部导航的选中态（颜色由 color selector 自动切换）。 */
    private void updateNavSelection() {
        navHome.setSelected(selectedTab == TAB_HOME);
        navWrong.setSelected(selectedTab == TAB_WRONG_BOOK);
        navSettings.setSelected(selectedTab == TAB_SETTINGS);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SELECTED_TAB, selectedTab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 用户回到 App，说明“未打开”状态结束：取消待触发的闹钟并清除已展示的提醒
        StudyReminderScheduler.cancel(this);
        ReminderReceiver.cancel(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 退到后台时按用户设置的开关与间隔注册下一次提醒
        StudyReminderScheduler.schedule(this);
    }
}
