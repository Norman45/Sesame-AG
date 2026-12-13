package io.github.aoguai.sesameag.hook.libxposed

import android.util.Log
import io.github.aoguai.sesameag.data.General
import io.github.aoguai.sesameag.hook.ApplicationHook
import io.github.aoguai.sesameag.hook.RuntimeIdentityGuard
import io.github.aoguai.sesameag.hook.XposedEnv
import io.github.aoguai.sesameag.util.Log as SesameLog
import io.github.aoguai.sesameag.util.ModuleStatus
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * Bridges the API 102 module lifecycle to the existing application hook runtime.
 *
 * The framework attaches [module] before [onModuleLoaded] runs. The adapter therefore only
 * exposes that interface to [ApplicationHook] after the supported runtime has been verified.
 */
internal class LibXposedRuntime(
    private val applicationHook: ApplicationHook,
) {
    private var processName: String? = null
    private var active = false
    private var packageReady = false

    fun onModuleLoaded(module: XposedModule, param: ModuleLoadedParam) {
        if (processName != null) {
            Log.w(TAG, "module=${General.MODULE_PACKAGE_NAME} Ignoring duplicate onModuleLoaded callback")
            module.log(Log.WARN, TAG, "Ignoring duplicate onModuleLoaded callback")
            return
        }

        val frameworkName = runCatching { module.frameworkName }.getOrDefault("Unknown")
        val apiVersion = runCatching { module.apiVersion }.getOrDefault(0)
        // 免 root 框架必须在校验模块身份前登记：NPatch 会给模块合成非主用户 uid，
        // 不先登记会被 module_non_primary_user 挡在入口。
        RuntimeIdentityGuard.setRootlessFramework(ModuleStatus.isRootlessFramework(frameworkName))

        val identityDecision = RuntimeIdentityGuard.verifyModuleLoaded(module.moduleApplicationInfo)
        if (!identityDecision.accepted) {
            Log.e(TAG, "module=${General.MODULE_PACKAGE_NAME} instance_rejected: ${identityDecision.reasonCode} process=${param.processName}")
            module.log(Log.ERROR, TAG, "instance_rejected: ${identityDecision.reasonCode}")
            module.detach()
            return
        }

        processName = param.processName
        if (!ModuleStatus.isSupportedLsposedFramework(frameworkName, apiVersion)) {
            // 0.1.4 行为：不因框架名称/API 版本拦截，仅告警后继续加载（兼容 LSPatch 等免 root 注入）。
            Log.w(TAG, "module=${General.MODULE_PACKAGE_NAME} Non-LSPosed runtime: $frameworkName API $apiVersion process=${param.processName}, continuing")
            module.log(
                Log.WARN,
                TAG,
                "Non-LSPosed runtime: $frameworkName API $apiVersion; continuing (restored 0.1.4 behavior)"
            )
        }

        active = true
        applicationHook.attachLibXposedRuntime(module)
        val frameworkVersion = runCatching { module.frameworkVersion }.getOrDefault("unknown")
        val frameworkVersionCode = runCatching { module.frameworkVersionCode }.getOrDefault(-1L)
        val moduleProcess = runCatching { module.moduleApplicationInfo.processName }.getOrDefault("unknown")
        SesameLog.setWarningErrorMirror { priority, message ->
            module.log(priority, TAG, message)
        }
        SesameLog.runtime(
            TAG,
            "Initialized for process ${param.processName}; framework=$frameworkName $frameworkVersion $frameworkVersionCode api=$apiVersion module_process=$moduleProcess",
        )
    }

    fun onPackageReady(module: XposedModule, param: PackageReadyParam) {
        if (!active || packageReady || param.packageName != General.PACKAGE_NAME) {
            return
        }

        val targetProcessName = processName ?: run {
            Log.e(TAG, "module=${General.MODULE_PACKAGE_NAME} Package callback arrived before module runtime initialization")
            module.log(Log.ERROR, TAG, "Package callback arrived before module runtime initialization")
            module.detach()
            return
        }
        val identityDecision = RuntimeIdentityGuard.verifyPackageReady(
            applicationInfo = param.applicationInfo,
            packageName = param.packageName,
            processName = targetProcessName,
        )
        if (!identityDecision.accepted) {
            val reasonCode = identityDecision.reasonCode ?: "unknown"
            val priority = if (reasonCode == "target_unsupported_process") Log.INFO else Log.ERROR
            Log.println(priority, TAG, "module=${General.MODULE_PACKAGE_NAME} instance_rejected: $reasonCode process=$targetProcessName")
            module.log(
                priority,
                TAG,
                "instance_rejected: $reasonCode process=$targetProcessName " +
                    "process_role=${if (targetProcessName == General.PACKAGE_NAME) "main" else "auxiliary"}",
            )
            module.detach()
            return
        }
        packageReady = true
        module.log(
            Log.INFO,
            TAG,
            "instance_accepted: process=$targetProcessName " +
                "process_role=${if (targetProcessName == General.PACKAGE_NAME) "main" else "capture_only"}",
        )

        try {
            XposedEnv.classLoader = param.classLoader
            XposedEnv.appInfo = param.applicationInfo
            XposedEnv.packageName = param.packageName
            XposedEnv.processName = targetProcessName
            applicationHook.loadPackage(param)
            SesameLog.runtime(TAG, "Hooked ${param.packageName} in process $targetProcessName via onPackageReady")
        } catch (t: Throwable) {
            Log.e(TAG, "module=${General.MODULE_PACKAGE_NAME} Hook failed process=$targetProcessName", t)
            module.log(Log.ERROR, TAG, "Hook failed - ${t.javaClass.simpleName}", t)
        } finally {
            // One scoped package is enough for this entry; hooks remain active after detaching.
            module.detach()
        }
    }

    private companion object {
        const val TAG = "LibXposedRuntime"
    }
}
