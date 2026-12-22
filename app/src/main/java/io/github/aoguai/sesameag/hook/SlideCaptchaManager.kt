package io.github.aoguai.sesameag.hook

import io.github.aoguai.sesameag.entity.AlipayVersion
import io.github.aoguai.sesameag.model.BaseModel
import io.github.aoguai.sesameag.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 自动过滑块/拼图验证入口。
 * 移植自 Sesame-GR（Dragon813/Sesame-GR）的验证实现：
 *
 * - 旧版支付宝（≤ 10.6.58.99999）：监控验证码页面与对话框，
 *   发现"向右滑动验证 / 拖动滑块"文本后自动定位滑块并模拟手势完成验证；
 * - 新版支付宝：使用拼图/RDS Hook 链（截图 + 缺口识别 + 拖动）自动过验证，
 *   并注册 XRiver 页面处理器作为补充。
 */
object SlideCaptchaManager {
    private const val TAG = "SlideCaptchaManager"

    /** 旧版滑动方案支持的支付宝版本上限，与 Sesame-GR 保持一致。 */
    private const val LEGACY_SLIDER_MAX_VERSION = "10.6.58.99999"

    private val legacySliderInstalled = AtomicBoolean(false)

    /**
     * 开关：读取基础设置中的"自动过滑块验证"。
     */
    @JvmStatic
    fun isSlideCaptchaEnabled(): Boolean = BaseModel.autoSlideCaptcha.value == true

    /**
     * 安装验证 Hook（幂等）。
     * 实际的滑动/提交动作会实时检查开关，安装后开关变化无需重启目标应用。
     */
    @JvmStatic
    fun install(classLoader: ClassLoader) {
        if (isLegacySliderVersion()) {
            if (isSlideCaptchaEnabled()) {
                installLegacySlider(classLoader)
            }
        } else {
            // 新版拼图 Hook 的每个回调都会实时检查开关，这里始终安装，
            // 避免开关在进程启动之后才打开时必须重启支付宝才生效。
            runCatching { PuzzleCaptchaHook.install(classLoader) }
                .onFailure { Log.printStackTrace("$TAG#installPuzzle", it) }
            // 页面处理器依赖 SimplePageManager 的页面/窗口监控（topActivity、dialogs）：
            // 旧版本分支由 installLegacySlider 打开；新版分支必须同样打开，
            // 否则注册的处理器拿不到 topActivity 和弹窗列表，等于死代码。
            SimplePageManager.enableWindowMonitoring(classLoader)
            // 部分验证以 XRiverActivity 页面形式弹出（H5 滑动/拼图），
            // 不经过 RDS Dialog Hook，这里同时注册页面处理器作为补充。
            registerPageCaptchaHandler()
        }
        Log.record(TAG, "自动过滑块验证已安装（版本 ${PuzzleHostCompat.getAlipayVersionString()}）")
    }

    private fun isLegacySliderVersion(): Boolean {
        val version = PuzzleHostCompat.getAlipayVersionString()
        if (version.isEmpty()) {
            return false
        }
        return runCatching {
            AlipayVersion(version) <= AlipayVersion(LEGACY_SLIDER_MAX_VERSION)
        }.getOrDefault(false)
    }

    /** 项目原有滑动验证实现：只用于旧版本，滑动过程在 Activity 处理回调中同步完成。 */
    private fun installLegacySlider(classLoader: ClassLoader) {
        if (!legacySliderInstalled.compareAndSet(false, true)) {
            return
        }
        SimplePageManager.enableWindowMonitoring(classLoader)
        SimplePageManager.addHandler(
            "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity",
            Captcha1Handler(),
        )
        SimplePageManager.addHandler(
            "com.eg.android.AlipayGphone.AlipayLogin",
            Captcha2Handler(),
        )
    }

    private fun registerPageCaptchaHandler() {
        runCatching {
            val legacy = Captcha1Handler()
            SimplePageManager.addHandler(
                "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity",
            ) { activity, root ->
                if (!isSlideCaptchaEnabled()) {
                    return@addHandler false
                }
                // 高版本先用拼图方案（截图+缺口识别+拖动）自动过验证；处理期间先让路，
                // 避免"滑动到底"把拼图拖坏。拼图失败后会自动回调本地滑动逻辑。
                if (PuzzleCaptchaSolver.isHandling()) {
                    Log.i(TAG, "XRiver 拼图自动验证进行中，暂缓本地滑动")
                    return@addHandler true
                }
                legacy.handleActivity(activity, root)
            }
        }.onFailure { Log.printStackTrace("$TAG#registerPageCaptchaHandler", it) }
    }
}
