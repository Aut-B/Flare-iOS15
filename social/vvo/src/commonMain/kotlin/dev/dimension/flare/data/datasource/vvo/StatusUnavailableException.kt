package dev.dimension.flare.data.datasource.vvo

/**
 * 微博「详情/评论」解析失败时的可展示异常：
 * - [message]（= userMessage）是**人话**，可直接给用户看（替代原来的 `status not found` / `KSUIKotlinException` 原文）。
 * - [diagnostics] 只用于诊断（HTTP 状态/是否命中 render_data/返回体摘要等），**不上屏**。
 */
public class StatusUnavailableException(
    userMessage: String,
    public val diagnostics: String,
) : Exception(userMessage)
