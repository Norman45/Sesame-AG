package io.github.aoguai.sesameag.hook;

/**
 * 本地版 XC_MethodHook：模拟 de.robv.android.xposed 的回调接口，
 * 供移植的拼图验证代码使用；实际 Hook 由 XpCompatEngine 通过 libxposed API 完成。
 */
public abstract class XC_MethodHook {

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    /**
     * 供引擎调度 before 回调：Java 包内可直接访问 protected 方法，
     * 但 Kotlin 只允许子类访问 protected，故由本类中转。
     */
    public final void dispatchBefore(MethodHookParam param) throws Throwable {
        beforeHookedMethod(param);
    }

    /** 供引擎调度 after 回调，理由同 {@link #dispatchBefore}。 */
    public final void dispatchAfter(MethodHookParam param) throws Throwable {
        afterHookedMethod(param);
    }

    public static class MethodHookParam {
        public Object thisObject;
        public Object[] args;
        private Object result;
        private boolean resultSet;
        public Throwable throwable;

        public Object getResult() {
            return result;
        }

        public Object setResult(Object result) {
            this.result = result;
            this.resultSet = true;
            return result;
        }

        /** 是否已在 before 阶段通过 setResult 设置返回值（用于阻断原流程）。 */
        public boolean isResultSet() {
            return resultSet;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public Throwable setThrowable(Throwable throwable) {
            this.throwable = throwable;
            return throwable;
        }

        /**
         * 供引擎回写原方法的真实返回值/异常：直接写字段，不置位 resultSet，
         * 这样 after 阶段的 setResult 仍能被检出来覆盖结果。
         */
        public void internalWriteBack(Object result, Throwable throwable) {
            this.result = result;
            this.throwable = throwable;
            this.resultSet = false;
        }
    }
}
