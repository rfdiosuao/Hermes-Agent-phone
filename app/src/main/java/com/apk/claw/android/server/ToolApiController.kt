package com.apk.claw.android.server

import android.util.Base64
import com.apk.claw.android.tool.ToolRegistry
import com.apk.claw.android.tool.ToolResult
import com.apk.claw.android.utils.XLog
import com.google.gson.Gson
import com.google.gson.JsonObject
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * 工具 API 控制器
 * 提供外部 HTTP API 用于执行 Android 工具操作
 * 需要 Token 验证
 */
object ToolApiController {

    private const val TAG = "ToolApiController"
    private const val MIME_JSON = "application/json"
    private const val MIME_JSON_UTF8 = "application/json; charset=utf-8"
    private val gson = Gson()

    /**
     * 验证 Token 并返回错误响应（如果失败）
     * @return null 表示验证通过，否则返回错误响应
     */
    fun checkAuth(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response? {
        if (!TokenValidator.validate(session)) {
            XLog.w(TAG, "Unauthorized API request from ${session.remoteIpAddress}")
            return jsonResponse(
                NanoHTTPD.Response.Status.UNAUTHORIZED,
                false,
                null,
                "Unauthorized: invalid or missing token"
            )
        }
        return null
    }

    /**
     * 处理 POST 请求的 JSON body（支持 UTF-8）
     */
    fun parseJsonBody(session: NanoHTTPD.IHTTPSession): JsonObject? {
        val files = mutableMapOf<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            XLog.e(TAG, "Failed to parse body: ${e.message}")
            return null
        }

        // NanoHTTPD 存储的可能是 bytes，需要检查
        val postData = files["postData"] ?: ""
        XLog.d(TAG, "Raw postData: $postData")

        return try {
            gson.fromJson(postData, JsonObject::class.java)
        } catch (e: Exception) {
            XLog.e(TAG, "Invalid JSON: ${e.message}, raw: $postData")
            null
        }
    }

    /**
     * 执行工具并返回响应
     */
    fun executeToolAndRespond(toolName: String, params: Map<String, Any>): NanoHTTPD.Response {
        XLog.d(TAG, "Execute tool: $toolName, params: $params")

        val result = try {
            ToolRegistry.executeTool(toolName, params)
        } catch (e: Exception) {
            XLog.e(TAG, "Tool execution error", e)
            ToolResult.error("Exception: ${e.message}")
        }

        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            result.isSuccess,
            result.data,
            result.error
        )
    }

    // ==================== 具体工具处理 ====================

    /**
     * 处理 tap 工具
     * POST /api/tool/tap
     * Body: {"x": 100, "y": 200}
     */
    fun handleTap(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val x = json.get("x")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing required parameter: x"
        )
        val y = json.get("y")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing required parameter: y"
        )

        return executeToolAndRespond("tap", mapOf("x" to x, "y" to y))
    }

    /**
     * 处理 swipe 工具
     * POST /api/tool/swipe
     * Body: {"start_x": 0, "start_y": 500, "end_x": 500, "end_y": 500, "duration_ms": 300}
     */
    fun handleSwipe(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val startX = json.get("start_x")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: start_x"
        )
        val startY = json.get("start_y")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: start_y"
        )
        val endX = json.get("end_x")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: end_x"
        )
        val endY = json.get("end_y")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: end_y"
        )
        val durationMs = json.get("duration_ms")?.asInt ?: 300

        return executeToolAndRespond(
            "swipe",
            mapOf(
                "start_x" to startX,
                "start_y" to startY,
                "end_x" to endX,
                "end_y" to endY,
                "duration_ms" to durationMs
            )
        )
    }

    /**
     * 处理 long_press 工具
     * POST /api/tool/long_press
     * Body: {"x": 100, "y": 200, "duration_ms": 1000}
     */
    fun handleLongPress(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val x = json.get("x")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: x"
        )
        val y = json.get("y")?.asInt ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: y"
        )
        val durationMs = json.get("duration_ms")?.asInt ?: 500

        return executeToolAndRespond(
            "long_press",
            mapOf("x" to x, "y" to y, "duration_ms" to durationMs)
        )
    }

    /**
     * 处理 screenshot 工具
     * GET /api/tool/screenshot
     * 返回 base64 编码的 PNG 图片
     */
    fun handleScreenshot(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val result = ToolRegistry.executeTool("take_screenshot", emptyMap())

        if (!result.isSuccess) {
            return jsonResponse(NanoHTTPD.Response.Status.OK, false, null, result.error)
        }

        // 结果是文件路径，读取并转为 base64
        val filePath = result.data
        val file = File(filePath)
        if (!file.exists()) {
            return jsonResponse(NanoHTTPD.Response.Status.OK, false, null, "Screenshot file not found")
        }

        val bytes = file.readBytes()
        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)

        return jsonResponse(NanoHTTPD.Response.Status.OK, true, base64, null)
    }

    /**
     * 处理 get_screen_info 工具
     * GET /api/tool/get_screen_info
     * 返回 UI 层级树
     */
    fun handleGetScreenInfo(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        return executeToolAndRespond("get_screen_info", emptyMap())
    }

    /**
     * 处理 find_node_info 工具
     * POST /api/tool/find_node_info
     * Body: {"text": "登录", "resource_id": "com.app:id/button"}
     */
    fun handleFindNodeInfo(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val params = mutableMapOf<String, Any>()
        if (json.has("text")) params["text"] = json.get("text").asString
        if (json.has("resource_id")) params["resource_id"] = json.get("resource_id").asString

        return executeToolAndRespond("find_node_info", params)
    }

    /**
     * 处理 open_app 工具
     * POST /api/tool/open_app
     * Body: {"package_name": "com.example.app"}
     */
    fun handleOpenApp(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val packageName = json.get("package_name")?.asString ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: package_name"
        )

        return executeToolAndRespond("open_app", mapOf("package_name" to packageName))
    }

    /**
     * 处理 input_text 工具
     * POST /api/tool/input_text
     * Body: {"text": "Hello World"}
     */
    fun handleInputText(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val text = json.get("text")?.asString ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: text"
        )

        return executeToolAndRespond("input_text", mapOf("text" to text))
    }

    /**
     * 处理 system_key 工具
     * POST /api/tool/system_key
     * Body: {"key": "back"}  // back, home, recent, notification, settings
     */
    fun handleSystemKey(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val key = json.get("key")?.asString ?: return jsonResponse(
            NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing: key"
        )

        return executeToolAndRespond("system_key", mapOf("key" to key))
    }

    /**
     * 处理 get_installed_apps 工具
     * GET /api/tool/get_installed_apps
     */
    fun handleGetInstalledApps(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        return executeToolAndRespond("get_installed_apps", emptyMap())
    }

    /**
     * 处理 wait 工具
     * POST /api/tool/wait
     * Body: {"duration_ms": 1000}
     */
    fun handleWait(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val durationMs = json.get("duration_ms")?.asInt ?: 1000

        return executeToolAndRespond("wait", mapOf("duration_ms" to durationMs))
    }

    /**
     * 处理 scroll_to_find 工具
     * POST /api/tool/scroll_to_find
     * Body: {"target_text": "目标文本", "direction": "down", "max_swipes": 10}
     */
    fun handleScrollToFind(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val json = parseJsonBody(session)
        if (json == null) {
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val params = mutableMapOf<String, Any>()
        if (json.has("target_text")) params["target_text"] = json.get("target_text").asString
        if (json.has("direction")) params["direction"] = json.get("direction").asString
        if (json.has("max_swipes")) params["max_swipes"] = json.get("max_swipes").asInt

        return executeToolAndRespond("scroll_to_find", params)
    }

    // ==================== 工具方法 ====================

    /**
     * 创建 JSON 响应（UTF-8）
     */
    private fun jsonResponse(
        status: NanoHTTPD.Response.IStatus,
        success: Boolean,
        data: String?,
        error: String?
    ): NanoHTTPD.Response {
        val json = JsonObject().apply {
            addProperty("success", success)
            if (data != null) addProperty("data", data)
            if (error != null) addProperty("error", error)
        }
        val response = NanoHTTPD.newFixedLengthResponse(status, MIME_JSON_UTF8, json.toString())
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type, X-AGENT-PHONE-TOKEN, X-APKCLAW-TOKEN")
        return response
    }

    /**
     * 获取可用工具列表
     * GET /api/tool/list
     */
    fun handleToolList(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val tools = ToolRegistry.getAllTools()
        val arr = com.google.gson.JsonArray()
        for (tool in tools) {
            val obj = JsonObject().apply {
                addProperty("name", tool.getName())
                addProperty("displayName", tool.getDisplayName())
                addProperty("description", tool.getDescription())
            }
            arr.add(obj)
        }

        val json = JsonObject().apply {
            addProperty("success", true)
            add("tools", arr)
        }
        val response = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, MIME_JSON_UTF8, json.toString())
        response.addHeader("Access-Control-Allow-Origin", "*")
        return response
    }
}
