package io.github.aoguai.sesameag.hook;

/**
 * 滑动验证码的坐标参数。
 * 移植自 Sesame-GR（Dragon813/Sesame-GR）自动滑块实现（去除 Lombok 依赖）。
 */
class SlideCoordinates {
    private final float startX;
    private final float startY;
    private final float endX;
    private final float endY;

    public SlideCoordinates(float startX, float startY, float endX, float endY) {
        this.startX = startX;
        this.startY = startY;
        this.endX = endX;
        this.endY = endY;
    }

    public float getStartX() {
        return startX;
    }

    public float getStartY() {
        return startY;
    }

    public float getEndX() {
        return endX;
    }

    public float getEndY() {
        return endY;
    }
}
