package io.github.aoguai.sesameag.hook

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.aoguai.sesameag.util.Log
import java.lang.ref.WeakReference
import java.util.ArrayList
import java.util.concurrent.ConcurrentHashMap

/**
 * A simplified PageManager - only keeps Activity monitoring and Dialog tracking.
 * 移植自 Sesame-GR（Dragon813/Sesame-GR）自动滑块实现，
 * Hook 调用适配芝麻粒 AG 的 libxposed API 102。
 */
@SuppressLint("StaticFieldLeak")
object SimplePageManager {
    private const val TAG = "SimplePageManager"

    fun interface ActivityFocusHandler {
        fun handleActivity(activity: Activity?, root: SimpleViewImage?): Boolean
    }

    private var mContextRef: WeakReference<Context>? = null
    private var mClassLoader: ClassLoader? = null
    private var topActivity: Activity? = null

    private val activityFocusHandlerMap = ConcurrentHashMap<String, ActivityFocusHandler>()

    // 主线程 Handler（复用项目原生调度方式）
    val handler = Handler(Looper.getMainLooper())

    private var taskDuration = 500
    @Volatile
    private var hasPendingActivityTask = false
    private var disable = false

    private val dialogs = ArrayList<WeakReference<Dialog>>()
    private var windowMonitorEnabled = false
    private var pageMonitorEnabled = false

    fun getContext(): Context? = mContextRef?.get()

    fun getClassLoader(): ClassLoader? = mClassLoader

    @JvmStatic
    fun getTopActivity(): Activity? = topActivity

    fun setTaskDuration(duration: Int) {
        taskDuration = duration
    }

    fun setDisable(disabled: Boolean) {
        disable = disabled
    }

    @JvmStatic
    fun addHandler(activityClassName: String, handler: ActivityFocusHandler) {
        activityFocusHandlerMap[activityClassName] = handler
    }

    @JvmStatic
    fun removeHandler(activityClassName: String) {
        activityFocusHandlerMap.remove(activityClassName)
    }

    @JvmStatic
    fun getDialogs(): ArrayList<WeakReference<Dialog>> = dialogs

    /**
     * 启用窗口与页面监控（幂等）。
     * Activity 监控挂钩系统 Application.dispatchActivityResumed，
     * 窗口监控挂钩 Dialog 构造函数与支付宝验证码对话框 show()。
     */
    @JvmStatic
    @Synchronized
    fun enableWindowMonitoring(classLoader: ClassLoader?) {
        if (classLoader != null) {
            mClassLoader = classLoader
        }
        Log.i(TAG, "启用窗口监控，窗口监控已启用: $windowMonitorEnabled")
        if (!pageMonitorEnabled) {
            enablePageMonitor()
            pageMonitorEnabled = true
        }
        if (!windowMonitorEnabled) {
            enableWindowMonitor()
            windowMonitorEnabled = true
        }
    }

    /**
     * 尝试在对话框中查找视图
     */
    @JvmStatic
    fun tryGetTopView(xpath: String): SimpleViewImage? {
        // 清理空引用
        val iterator = dialogs.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().get() == null) {
                iterator.remove()
            }
        }

        for (dialogWeakReference in dialogs) {
            val dialog = dialogWeakReference.get()
            if (dialog == null || !dialog.isShowing) {
                continue
            }
            val decorView = dialog.window?.decorView ?: continue
            Log.d(TAG, "  - 对话框: " + dialog.javaClass.name + ", 正在显示: " + dialog.isShowing)
            debugPrintAllTextViews(decorView, 0)

            val viewImage = SimpleViewImage(decorView)
            val results = SimpleXpathParser.evaluate(viewImage, xpath)
            if (results.isNotEmpty()) {
                return results[0]
            }
        }
        return null
    }

    /**
     * 打印所有 TextView 的文本内容（用于调试）
     */
    private fun debugPrintAllTextViews(view: View, depth: Int) {
        val indent = "  ".repeat(depth)
        if (view is TextView) {
            val text = view.text?.toString() ?: ""
            val contentDesc = view.contentDescription?.toString() ?: ""
            if (text.isNotEmpty() || contentDesc.isNotEmpty()) {
                Log.d(TAG, "${indent}文本视图[${view.javaClass.simpleName}] 文本='$text' 内容描述='$contentDesc'")
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                debugPrintAllTextViews(view.getChildAt(i), depth + 1)
            }
        }
    }

    /**
     * 启用 Activity 监控
     */
    private fun enablePageMonitor() {
        try {
            val method = Application::class.java.getDeclaredMethod(
                "dispatchActivityResumed",
                Activity::class.java,
            )
            method.isAccessible = true
            ApplicationHook.requireXposedInterface().hook(method).intercept { chain ->
                topActivity = chain.args[0] as Activity
                if (mContextRef?.get() == null) {
                    mContextRef = WeakReference(topActivity!!.applicationContext)
                }
                mClassLoader = topActivity!!.classLoader
                triggerActivity()
                chain.proceed()
            }
        } catch (e: Throwable) {
            Log.e(TAG, "挂钩 Activity->dispatchActivityResumed 错误: ", e)
        }
    }

    /**
     * 如果对话框不存在则添加到监控列表
     */
    private fun addDialogIfNotExists(dialog: Dialog, source: String) {
        var exists = false
        for (ref in dialogs) {
            if (ref.get() === dialog) {
                exists = true
                break
            }
        }

        if (!exists) {
            dialogs.add(WeakReference(dialog))
            Log.d(TAG, "对话框已从 $source 添加，总数: ${dialogs.size}")
            triggerDialogProcessing()
        } else {
            Log.d(TAG, "对话框从 $source 已存在于列表中")
        }
    }

    /**
     * 挂钩对话框构造函数
     */
    private fun hookDialogConstructor(vararg parameterTypes: Class<*>) {
        val paramStr = parameterTypes.joinToString(",") { it.simpleName }
        try {
            val ctor = Dialog::class.java.getDeclaredConstructor(*parameterTypes)
            ctor.isAccessible = true
            ApplicationHook.requireXposedInterface().hook(ctor).intercept { chain ->
                chain.proceed()
                val dialog = chain.thisObject as? Dialog
                if (dialog != null) {
                    addDialogIfNotExists(dialog, "构造函数($paramStr)")
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "挂钩对话框构造函数($paramStr) 错误: ", e)
        }
    }

    /**
     * 启用对话框监控
     */
    private fun enableWindowMonitor() {
        Log.i(TAG, "启用窗口监控被调用，类加载器: ${mClassLoader?.javaClass?.name ?: "null"}")

        // Hook Dialog 不同构造函数
        hookDialogConstructor(Context::class.java)
        hookDialogConstructor(Context::class.java, Int::class.javaPrimitiveType!!)
        try {
            // 兼容带OnCancelListener的构造函数
            val onCancelListenerClass = Class.forName("android.content.DialogInterface\$OnCancelListener")
            hookDialogConstructor(Context::class.java, Boolean::class.javaPrimitiveType!!, onCancelListenerClass)
        } catch (e: ClassNotFoundException) {
            Log.e(TAG, "找不到DialogInterface.OnCancelListener类", e)
        }

        // Hook 支付宝验证码对话框
        try {
            val captchaDialogClass = Class.forName(
                "com.alipay.rdssecuritysdk.v3.captcha.view.CaptchaDialog",
                false,
                mClassLoader,
            )
            val showMethod = captchaDialogClass.getDeclaredMethod("show")
            showMethod.isAccessible = true
            ApplicationHook.requireXposedInterface().hook(showMethod).intercept { chain ->
                chain.proceed()
                val dialog = chain.thisObject as? Dialog
                if (dialog != null) {
                    addDialogIfNotExists(dialog, "CaptchaDialog.show()")
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "挂钩 CaptchaDialog.show() 错误: ", e)
        }
    }

    /**
     * 触发 Activity 处理
     */
    private fun triggerActivity() {
        triggerPendingActivityHandler("Activity 已恢复")
    }

    /**
     * 触发 Dialog 处理
     */
    private fun triggerDialogProcessing() {
        triggerPendingActivityHandler("Dialog 已创建")
    }

    /**
     * 触发待处理的 Activity 处理器
     */
    private fun triggerPendingActivityHandler(source: String) {
        val activity = topActivity
        if (activity == null) {
            Log.e(TAG, "无法从 $source 触发处理器，未找到顶层 Activity")
            return
        }

        val handler = activityFocusHandlerMap[activity.javaClass.name]
        if (handler == null) {
            Log.d(TAG, "未找到 ${activity.javaClass.name} 的处理器，来源: $source")
            return
        }

        if (hasPendingActivityTask) {
            Log.d(TAG, "跳过从 $source 触发，已有待处理任务")
            return
        }

        hasPendingActivityTask = true
        Log.i(TAG, "从 $source 触发 ${activity.javaClass.name} 的处理器")
        triggerActivityActive(activity, handler, 0)
    }

    /**
     * 延迟触发 Activity 处理
     */
    private fun triggerActivityActive(
        activity: Activity,
        activityFocusHandler: ActivityFocusHandler,
        triggerCount: Int,
    ) {
        if (disable) {
            Log.i(TAG, "页面触发管理器已禁用")
            return
        }

        handler.postDelayed({
            try {
                hasPendingActivityTask = false

                // 执行处理器逻辑
                val decorView = activity.window?.decorView
                if (decorView != null && activityFocusHandler.handleActivity(activity, SimpleViewImage(decorView))) {
                    return@postDelayed // 处理成功直接返回，终止重试
                }
            } catch (throwable: Throwable) {
                Log.e(TAG, "处理 Activity 出错: ${activity.javaClass.name}", throwable)
            }

            // 递归重试（最多10次，与原逻辑一致）
            if (triggerCount <= 10) {
                triggerActivityActive(activity, activityFocusHandler, triggerCount + 1)
            } else {
                Log.w(TAG, "Activity 事件触发失败次数过多: ${activityFocusHandler.javaClass.name}")
            }
        }, taskDuration.toLong())
    }
}
