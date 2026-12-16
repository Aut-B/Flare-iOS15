package dev.dimension.flare.ui.presenter.status

public object StatusShareImageLimits {
    // 原 48MB(12M px) 对带图长帖太低，直接判「内容过大」失败。
    // 放宽到 40M px（约 160MB 位图）：Android 常见机型可分配；真超了由调用方捕获 OOM 给明确文案。
    public fun canRender(
        width: Int,
        height: Int,
    ): Boolean = width in 1..16_384 && height in 1..65_536 && width.toLong() * height <= 40_000_000
}
