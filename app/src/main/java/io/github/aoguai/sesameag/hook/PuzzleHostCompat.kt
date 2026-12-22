package io.github.aoguai.sesameag.hook

import android.content.Context
import io.github.aoguai.sesameag.storage.PrivateStorage
import io.github.aoguai.sesameag.util.Log
import java.io.File
import java.lang.reflect.Method

/**
 * 移植拼图验证代码所需的宿主访问与反射工具：
 * 上下文、进程名、支付宝版本、findAndHookMethod/callMethod/findClass，
 * 以及拼图历史与样本文件的读写。
 */
object PuzzleHostCompat {
    private const val TAG = "PuzzleHostCompat"

    @JvmStatic
    fun getContext(): Context? = ApplicationHook.appContext

    @JvmStatic
    fun getContextClassLoader(): ClassLoader? = getContext()?.classLoader

    @JvmStatic
    fun getProcessName(): String? = runCatching { XposedEnv.processName }.getOrNull()

    @JvmStatic
    fun getAlipayVersionString(): String = ApplicationHook.alipayVersion.versionString

    /**
     * 查找方法（沿父类向上查找），等价 XposedHelpers.findMethodExact 的宽松版。
     */
    @JvmStatic
    fun findMethod(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): Method {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching {
                return current.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }
            }
            current = current.superclass
        }
        return clazz.getMethod(name, *parameterTypes).apply { isAccessible = true }
    }

    /**
     * 等价 XposedHelpers.findAndHookMethod：最后一个参数为回调，其余为参数类型。
     */
    @JvmStatic
    fun findAndHookMethod(
        clazz: Class<*>,
        methodName: String,
        vararg parameterTypesAndCallback: Any?,
    ) {
        val types = parameterTypesAndCallback.dropLast(1).map { it as Class<*> }.toTypedArray()
        val callback = parameterTypesAndCallback.last() as XC_MethodHook
        hookMethod(findMethod(clazz, methodName, *types), callback)
    }

    /**
     * 等价 XposedHelpers.hookMethod。
     */
    @JvmStatic
    fun hookMethod(method: java.lang.reflect.Member, callback: XC_MethodHook) {
        XpCompatEngine.hookMethod(method, callback)
    }

    /**
     * 等价 XposedHelpers.callMethod：按名称与参数个数匹配方法，参数类型宽松兼容。
     */
    @JvmStatic
    fun callMethod(target: Any, methodName: String, vararg args: Any?): Any? =
        invokeMatchingMethod(target.javaClass, methodName, target, args)

    /**
     * 等价 XposedHelpers.callStaticMethod。
     */
    @JvmStatic
    fun callStaticMethod(clazz: Class<*>, methodName: String, vararg args: Any?): Any? =
        invokeMatchingMethod(clazz, methodName, null, args)

    /**
     * 等价 XposedHelpers.findClass。
     */
    @JvmStatic
    fun findClass(className: String, classLoader: ClassLoader?): Class<*> {
        val loader = classLoader ?: PuzzleHostCompat::class.java.classLoader
        return Class.forName(className, false, loader)
    }

    private fun invokeMatchingMethod(
        clazz: Class<*>,
        methodName: String,
        target: Any?,
        args: Array<out Any?>,
    ): Any? {
        val candidates = clazz.methods.toList() + clazz.declaredMethods.toList()
        val matched = candidates.firstOrNull { method ->
            method.name == methodName &&
                method.parameterCount == args.size &&
                args.indices.all { i ->
                    val expected = method.parameterTypes[i]
                    val actual = args[i]
                    actual == null || isCompatible(expected, actual)
                }
        } ?: throw NoSuchMethodException("${clazz.name}.$methodName(${args.size} args)")
        matched.isAccessible = true
        return matched.invoke(target, *args)
    }

    private fun isCompatible(expected: Class<*>, actual: Any): Boolean {
        val boxed = when (expected) {
            java.lang.Boolean.TYPE -> java.lang.Boolean::class.java
            java.lang.Integer.TYPE -> java.lang.Integer::class.java
            java.lang.Long.TYPE -> java.lang.Long::class.java
            java.lang.Double.TYPE -> java.lang.Double::class.java
            java.lang.Float.TYPE -> java.lang.Float::class.java
            else -> expected
        }
        return boxed.isAssignableFrom(actual.javaClass)
    }
}

/**
 * 拼图历史与样本文件的存储位置与读写（替代 GR 的 FileUtil）。
 */
object PuzzleFiles {
    private const val TAG = "PuzzleFiles"

    @JvmStatic
    fun mainDirectoryFile(): File {
        val root = File(PrivateStorage.root, "puzzle")
        if (!root.exists()) {
            runCatching { root.mkdirs() }
                .onFailure { Log.e(TAG, "创建拼图目录失败: $it") }
        }
        return root
    }

    @JvmStatic
    fun readFromFile(file: File): String {
        if (!file.exists() || !file.canRead()) {
            return ""
        }
        return runCatching { file.readText(Charsets.UTF_8) }
            .onFailure { Log.e(TAG, "读取拼图文件失败: $it") }
            .getOrDefault("")
    }

    @JvmStatic
    fun write2File(content: String, file: File): Boolean {
        return runCatching {
            file.parentFile?.let { if (!it.exists()) it.mkdirs() }
            file.writeText(content, Charsets.UTF_8)
            true
        }.onFailure { Log.e(TAG, "写入拼图文件失败: $it") }.getOrDefault(false)
    }
}
