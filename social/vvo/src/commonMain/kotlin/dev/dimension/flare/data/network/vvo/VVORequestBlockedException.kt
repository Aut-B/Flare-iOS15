package dev.dimension.flare.data.network.vvo

/**
 * 微博风控/频率限制（HTTP 432/429 等）返回非 JSON 体时的「可展示」异常：
 * message 直接给人看（替代原始 `Expected response body ... tjl/s3i` 反序列化崩溃）。
 */
public class VVORequestBlockedException(
    message: String,
) : Exception(message)