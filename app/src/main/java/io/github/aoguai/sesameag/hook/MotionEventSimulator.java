package io.github.aoguai.sesameag.hook;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

import io.github.aoguai.sesameag.util.Log;
import io.github.aoguai.sesameag.util.RandomUtil;

/**
 * 模拟系统级 MotionEvent 的工具类.
 * 用于执行如滑动等自动化操作。
 * 移植自 Sesame-GR（Dragon813/Sesame-GR）自动滑块实现。
 *
 * 说明：触摸事件必须在主线程派发，因此整条轨迹通过 Handler.postDelayed 分步排队，
 * 不使用 Thread.sleep，避免阻塞主线程造成掉帧或 ANR。
 */
public class MotionEventSimulator {
    private static final String TAG = "MotionEventSimulator";
    private static final Random RANDOM = new Random();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /** 滑动轨迹分步数。 */
    private static final int STEPS = 15;

    /**
     * 异步模拟一个从起点到终点的滑动操作.
     *
     * @param view     要在其上执行滑动操作的视图 (通常是滑块本身).
     * @param startX   滑动的屏幕绝对 X 坐标起点.
     * @param startY   滑动的屏幕绝对 Y 坐标起点.
     * @param endX     滑动的屏幕绝对 X 坐标终点.
     * @param endY     滑动的屏幕绝对 Y 坐标终点.
     * @param duration 滑动动画的总时长 (毫秒).
     */
    public static void simulateSwipe(View view, float startX, float startY, float endX, float endY, long duration) {
        // 确保所有UI操作都在主线程执行
        MAIN_HANDLER.post(() -> {
            Log.i(TAG, "准备在视图 " + view.getClass().getSimpleName() + " 上模拟滑动");
            Log.d(TAG, "从 (" + startX + ", " + startY + ") -> (" + endX + ", " + endY + ")，持续时间: " + duration + "ms");

            if (!view.isShown() || !view.isEnabled()) {
                Log.e(TAG, "滑动失败: 目标视图不可见或未启用.", null);
                return;
            }

            final long downTime = SystemClock.uptimeMillis();
            final long stepDuration = Math.max(1L, (duration - 100) / STEPS);
            final float xStep = (endX - startX) / STEPS;
            final float yStep = (endY - startY) / STEPS;

            try {
                // 1. 发送 ACTION_DOWN 事件，标志着手指按下
                dispatchTouchEvent(view, MotionEvent.ACTION_DOWN, startX, startY, downTime, downTime);
            } catch (Throwable e) {
                Log.e(TAG, "派发按下事件时发生异常", e);
                return;
            }

            // 按下后短暂延迟，更像人操作；随后分步 postDelayed 推进轨迹
            long pressDelay = RandomUtil.nextLong(30, 80);
            MAIN_HANDLER.postDelayed(
                    () -> moveStep(view, downTime, startX, startY, xStep, yStep, endX, endY, stepDuration, duration, 1),
                    pressDelay);
        });
    }

    /**
     * 重载方法，使用默认滑动时长
     */
    public static void simulateSwipe(View view, float startX, float startY, float endX, float endY) {
        simulateSwipe(view, startX, startY, endX, endY, 800L);
    }

    /**
     * 逐步推进滑动轨迹：每步派发一个 ACTION_MOVE，然后把自己再排到下一步；
     * 走完 STEPS 步后派发 ACTION_UP。全程不占用主线程执行时间。
     */
    private static void moveStep(View view, long downTime, float startX, float startY,
                                 float xStep, float yStep, float endX, float endY,
                                 long stepDuration, long duration, int step) {
        if (step > STEPS) {
            try {
                // 3. 发送 ACTION_UP 事件，标志着手指抬起
                dispatchTouchEvent(view, MotionEvent.ACTION_UP, endX, endY, downTime, downTime + duration);
                Log.i(TAG, "模拟滑动事件序列发送完毕.");
            } catch (Throwable e) {
                Log.e(TAG, "派发抬起事件时发生异常", e);
            }
            return;
        }

        try {
            float currentX = startX + xStep * step + RandomUtil.nextInt(-3, 4); // 增加微小随机抖动
            float currentY = startY + yStep * step + RandomUtil.nextInt(-2, 3);
            long eventTime = downTime + stepDuration * step;
            dispatchTouchEvent(view, MotionEvent.ACTION_MOVE, currentX, currentY, downTime, eventTime);
        } catch (Throwable e) {
            Log.e(TAG, "派发移动事件时发生异常", e);
            return;
        }

        MAIN_HANDLER.postDelayed(
                () -> moveStep(view, downTime, startX, startY, xStep, yStep, endX, endY, stepDuration, duration, step + 1),
                stepDuration);
    }

    /**
     * 辅助函数，用于创建和派发 MotionEvent.
     */
    private static void dispatchTouchEvent(View view, int action, float x, float y, long downTime, long eventTime) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[1];
        MotionEvent.PointerProperties pointerProps = new MotionEvent.PointerProperties();
        pointerProps.id = 0;
        pointerProps.toolType = MotionEvent.TOOL_TYPE_FINGER;
        properties[0] = pointerProps;

        MotionEvent.PointerCoords[] cords = new MotionEvent.PointerCoords[1];
        MotionEvent.PointerCoords pointerCoords = new MotionEvent.PointerCoords();
        pointerCoords.x = x;
        pointerCoords.y = y;
        pointerCoords.pressure = 1f;
        pointerCoords.size = 1f;
        cords[0] = pointerCoords;

        MotionEvent event = MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                1,
                properties,
                cords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                0,
                0
        );

        view.dispatchTouchEvent(event);
        event.recycle(); // 回收事件，避免内存泄漏
    }
}
