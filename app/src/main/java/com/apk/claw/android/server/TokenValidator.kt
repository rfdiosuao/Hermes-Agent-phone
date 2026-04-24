package com.apk.claw.android.server

import com.apk.claw.android.utils.KVUtils
import com.apk.claw.android.utils.XLog
import fi.iki.elonen.NanoHTTPD

/**
 * API Token 验证器
 * 用于验证外部 HTTP API 请求的身份
 */
object TokenValidator {

    private const val TAG = "TokenValidator"

    /**
     * Token header 名称（NanoHTTPD 会将 header 名称转为小写）
     */
    private const val HEADER_NAME_LOWER = "x-agent-phone-token"
    private const val LEGACY_HEADER_NAME_LOWER = "x-apkclaw-token"

    /**
     * 验证请求中的 Token
     * @param session HTTP 请求会话
     * @return true 表示验证通过
     */
    fun validate(session: NanoHTTPD.IHTTPSession): Boolean {
        // NanoHTTPD headers map 的 key 是小写的
        val providedToken = session.headers[HEADER_NAME_LOWER]
            ?: session.headers[LEGACY_HEADER_NAME_LOWER]
        val storedToken = KVUtils.getApiToken()

        XLog.d(TAG, "Token validation: provided=$providedToken, stored=$storedToken")

        // 如果没有设置 Token，拒绝所有请求（安全默认）
        if (storedToken.isEmpty()) {
            XLog.w(TAG, "No API token configured, rejecting request")
            return false
        }

        // Token 不匹配
        if (providedToken != storedToken) {
            XLog.w(TAG, "Invalid API token provided: expected=$storedToken, got=$providedToken")
            return false
        }

        XLog.i(TAG, "Token validation successful")
        return true
    }

    /**
     * 检查是否已配置 Token
     */
    fun isTokenConfigured(): Boolean {
        return KVUtils.getApiToken().isNotEmpty()
    }

    /**
     * 设置新的 API Token
     */
    fun setToken(token: String) {
        KVUtils.setApiToken(token)
        XLog.i(TAG, "API token updated: ${getMaskedToken()}")
    }

    /**
     * 获取当前 Token（用于显示，已脱敏）
     */
    fun getMaskedToken(): String {
        val token = KVUtils.getApiToken()
        if (token.isEmpty()) return ""
        if (token.length <= 4) return token
        return "*".repeat(token.length - 4) + token.takeLast(4)
    }

    /**
     * 清除 Token
     */
    fun clearToken() {
        KVUtils.setApiToken("")
        XLog.i(TAG, "API token cleared")
    }
}
