package io.github.aoguai.sesameag.hook

import io.github.aoguai.sesameag.util.Log
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Member

/**
 * 精简版 Xposed 兼容引擎：把移植代码里的 hookMethod/hookAllConstructors
 * 调用桥接到芝麻粒 AG 的 libxposed API 102。
 */
object XpCompatEngine {
    private const val TAG = "XpCompatEngine"

    /**
     * Hook 方法（或构造函数）。
     * 语义与 de.robv XposedBridge.hookMethod 对齐：
     * - before 中 param.setResult(...) 时跳过原方法（setResult(null) 即阻断）；
     * - before 中 param.setThrowable(...) 时跳过原方法并抛出该异常；
     * - 原方法抛异常时 after 仍被调用，可通过 param.getThrowable() 读取，
     *   after 中 setResult 可覆盖结果（清除异常），setThrowable 可替换异常。
     */
    @JvmStatic
    fun hookMethod(method: Member, callback: XC_MethodHook) {
        // libxposed 102 的 hook(...) 只接受 Executable（Method/Constructor）。
        val executable = method as? Executable
            ?: throw IllegalArgumentException("仅支持方法或构造函数: $method")
        ApplicationHook.requireXposedInterface().hook(executable).intercept { chain ->
            val param = XC_MethodHook.MethodHookParam()
            param.thisObject = chain.thisObject
            // Chain.args 是 List，MethodHookParam.args 是数组；移植代码只读不写，复制即可。
            param.args = chain.args.toTypedArray()
            try {
                callback.dispatchBefore(param)
            } catch (t: Throwable) {
                // 与 XposedBridge 一致：回调自身异常只记录，不改变原流程。
                Log.printStackTrace("$TAG#before", t)
            }
            var result: Any? = param.getResult()
            var throwable: Throwable? = param.getThrowable()
            // before 已 setResult / setThrowable 时阻断原方法，Xposed 语义如此。
            if (!param.isResultSet && throwable == null) {
                try {
                    result = chain.proceed()
                    throwable = null
                } catch (t: Throwable) {
                    result = null
                    throwable = t
                }
            }
            // 回写真实结果/异常但不置位 resultSet：否则下面的 isResultSet 恒为真，
            // 原方法抛出的异常会被吞成 null，after 里的 setThrowable 也会变成死代码。
            param.internalWriteBack(result, throwable)
            try {
                callback.dispatchAfter(param)
            } catch (t: Throwable) {
                Log.printStackTrace("$TAG#after", t)
            }
            if (param.isResultSet) {
                // before 阻断，或 after 用 setResult 覆盖（含清除异常）。
                return@intercept param.getResult()
            }
            val finalThrowable = param.getThrowable()
            if (finalThrowable != null) {
                throw finalThrowable
            }
            param.getResult()
        }
    }

    /**
     * Hook 所有构造函数
     */
    @JvmStatic
    fun hookAllConstructors(hookClass: Class<*>, callback: XC_MethodHook) {
        for (constructor in hookClass.declaredConstructors) {
            hookMethod(constructor, callback)
        }
    }
}
