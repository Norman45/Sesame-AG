package io.github.aoguai.sesameag.hook;

/**
 * 验证码处理器 - 处理目标应用验证码页面
 * 使用精简版框架自动识别和处理各种验证码场景。
 * 移植自 Sesame-GR（Dragon813/Sesame-GR）自动滑块实现。
 */
public class Captcha1Handler extends BaseCaptchaHandler implements SimplePageManager.ActivityFocusHandler {

    /**
     * 获取滑动路径在 DataStore 中的存储 key
     */
    @Override
    public String getSlidePathKey() {
        return "slide_path_Sheng_Huo";
    }

}
