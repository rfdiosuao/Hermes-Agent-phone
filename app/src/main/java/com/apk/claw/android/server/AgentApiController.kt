package com.apk.claw.android.server

import com.apk.claw.android.ClawApplication
import com.apk.claw.android.agent.AgentCallback
import com.apk.claw.android.agent.AgentConfig
import com.apk.claw.android.agent.AgentService
import com.apk.claw.android.agent.AgentServiceFactory
import com.apk.claw.android.floating.FloatingCircleManager
import com.apk.claw.android.service.ClawAccessibilityService
import com.apk.claw.android.tool.ToolResult
import com.apk.claw.android.workflow.WorkflowTemplateManager
import com.apk.claw.android.workflow.TemplateExecutionResult
import com.apk.claw.android.utils.KVUtils
import com.apk.claw.android.utils.XLog
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Agent API 控制器
 * 提供外部 HTTP API 用于让 Agent 智能执行任务
 */
object AgentApiController {

    private const val TAG = "AgentApiController"
    private const val MIME_JSON = "application/json"
    private const val MIME_JSON_UTF8 = "application/json; charset=utf-8"
    private val gson = Gson()

    // Agent 服务实例（独立于主 App 的 Agent）
    private var agentService: AgentService? = null

    // 任务执行锁，防止并发任务
    private val taskLock = Object()
    @Volatile
    private var isTaskRunning = false

    /**
     * 验证 Token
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
     * 处理执行任务请求
     * POST /api/agent/execute_task
     * Body: {"prompt": "打开微信", "use_template": true, "template_params": {"contact_name": "张三"}}
     *
     * 这是一个同步 API，会等待 Agent 完成任务后返回结果
     * 最长等待时间：120 秒
     *
     * 新增参数:
     * - use_template: 是否优先使用模板执行（默认 true）
     * - template_params: 模板参数（替换模板中的占位符）
     * - force_agent: 强制使用 Agent 执行，跳过模板匹配（默认 false）
     */
    fun handleExecuteTask(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        // 检查无障碍服务
        if (ClawAccessibilityService.getInstance() == null) {
            return jsonResponse(
                NanoHTTPD.Response.Status.OK,
                false,
                null,
                "Accessibility service is not running"
            )
        }

        // 检查 LLM 配置
        if (!KVUtils.hasLlmConfig()) {
            return jsonResponse(
                NanoHTTPD.Response.Status.OK,
                false,
                null,
                "LLM not configured. Please configure LLM in Settings first."
            )
        }

        // 检查是否有任务正在执行
        synchronized(taskLock) {
            if (isTaskRunning) {
                return jsonResponse(
                    NanoHTTPD.Response.Status.OK,
                    false,
                    null,
                    "A task is already running, please wait"
                )
            }
            isTaskRunning = true
        }

        val json = ToolApiController.parseJsonBody(session)
        if (json == null) {
            synchronized(taskLock) { isTaskRunning = false }
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Invalid JSON body")
        }

        val prompt = json.get("prompt")?.asString
        if (prompt.isNullOrEmpty()) {
            synchronized(taskLock) { isTaskRunning = false }
            return jsonResponse(NanoHTTPD.Response.Status.BAD_REQUEST, false, null, "Missing required parameter: prompt")
        }

        // 解析模板相关参数
        val useTemplate = json.get("use_template")?.asBoolean ?: true  // 默认优先使用模板
        val forceAgent = json.get("force_agent")?.asBoolean ?: false   // 强制 Agent 执行

        val templateParams = mutableMapOf<String, String>()
        if (json.has("template_params")) {
            val paramsObj = json.getAsJsonObject("template_params")
            paramsObj.entrySet().forEach { (key, value) ->
                if (value.isJsonPrimitive) {
                    templateParams[key] = value.asString
                }
            }
        }

        XLog.i(TAG, "Executing Agent task: $prompt, useTemplate=$useTemplate, forceAgent=$forceAgent")

        // 1. 如果允许使用模板，先尝试模板匹配和执行
        if (useTemplate && !forceAgent) {
            val matchedTemplate = WorkflowTemplateManager.matchTemplate(prompt)
            if (matchedTemplate != null && matchedTemplate.successRate() >= 0.6f) {
                val resolvedTemplateParams = WorkflowTemplateManager.resolveTemplateParams(
                    template = matchedTemplate,
                    userPrompt = prompt,
                    providedParams = templateParams
                )

                if (resolvedTemplateParams.missingParams.isEmpty()) {
                    XLog.i(TAG, "Using template: ${matchedTemplate.name}, successRate=${matchedTemplate.successRate()}, params=${resolvedTemplateParams.params}")

                    // 显示悬浮窗运行状态
                    FloatingCircleManager.setRunningStateFromApi(1)

                    val templateResult = WorkflowTemplateManager.executeTemplate(matchedTemplate, resolvedTemplateParams.params)

                    synchronized(taskLock) { isTaskRunning = false }

                    if (templateResult.success) {
                        FloatingCircleManager.setSuccessState()
                    } else {
                        FloatingCircleManager.setErrorState()
                    }

                    val data = JsonObject().apply {
                        addProperty("success", templateResult.success)
                        addProperty("mode", "template")
                        addProperty("templateId", templateResult.templateId)
                        addProperty("templateName", matchedTemplate.name)
                        addProperty("stepsExecuted", templateResult.stepsExecuted)
                        addProperty("stepsTotal", templateResult.stepsTotal)
                        addProperty("executionTimeMs", templateResult.executionTimeMs)
                        addProperty("answer", if (templateResult.success) "任务完成" else "")
                        addProperty("error", templateResult.errorMessage ?: "")
                    }

                    return jsonResponse(NanoHTTPD.Response.Status.OK, templateResult.success, gson.toJson(data), null)
                }

                XLog.i(
                    TAG,
                    "Template matched but params missing (${resolvedTemplateParams.missingParams.joinToString(", ")}), falling back to Agent"
                )
            }
        }

        // 2. 模板不匹配或强制 Agent 执行 → 使用 Agent 执行

        // 初始化 Agent（如果需要）
        try {
            initAgentIfNeeded()
        } catch (e: Exception) {
            XLog.e(TAG, "Failed to initialize Agent", e)
            synchronized(taskLock) { isTaskRunning = false }
            return jsonResponse(NanoHTTPD.Response.Status.OK, false, null, "Failed to initialize Agent: ${e.message}")
        }

        // 同步执行任务，等待完成
        val resultLatch = CountDownLatch(1)
        val resultRef = AtomicReference<TaskExecuteResult>()

        // 工具调用记录（用于学习模板）
        val toolCallRecords = mutableListOf<WorkflowTemplateManager.ToolCallRecord>()
        var detectedAppName: String? = null

        // 先按 Home 键回到桌面
        ClawAccessibilityService.getInstance()?.pressHome()

        // 显示悬浮窗运行状态
        FloatingCircleManager.setRunningStateFromApi(1)

        agentService?.executeTask(prompt, object : AgentCallback {
            override fun onLoopStart(round: Int) {
                XLog.d(TAG, "Agent loop start: round=$round")
                // 更新悬浮窗轮数
                FloatingCircleManager.setRunningStateFromApi(round)
            }

            override fun onContent(round: Int, content: String) {
                XLog.d(TAG, "Agent content: $content")
            }

            override fun onToolCall(round: Int, toolId: String, toolName: String, parameters: String) {
                XLog.d(TAG, "Tool call: $toolName($toolId), params=$parameters")

                // 记录工具调用（用于学习模板）
                try {
                    val paramsMap: Map<String, Any> = if (parameters.isNotEmpty()) {
                        gson.fromJson(parameters, object : TypeToken<Map<String, Any>>() {}.type) ?: emptyMap()
                    } else {
                        emptyMap()
                    }

                    // 检测应用名
                    if (toolId == "open_app" && paramsMap.containsKey("package_name")) {
                        val packageName = paramsMap["package_name"] as String
                        detectedAppName = getAppNameFromPackage(packageName)
                    }

                    toolCallRecords.add(WorkflowTemplateManager.ToolCallRecord(
                        toolName = toolId,
                        params = paramsMap,
                        description = toolName,
                        waitFor = 500
                    ))
                } catch (e: Exception) {
                    XLog.w(TAG, "Failed to record tool call: ${e.message}")
                }
            }

            override fun onToolResult(round: Int, toolId: String, toolName: String, parameters: String, result: ToolResult) {
                XLog.d(TAG, "Tool result: $toolName, success=${result.isSuccess}")
            }

            override fun onComplete(round: Int, finalAnswer: String, totalTokens: Int) {
                XLog.i(TAG, "Task complete: rounds=$round, tokens=$totalTokens")
                resultRef.set(TaskExecuteResult(success = true, answer = finalAnswer, rounds = round, tokens = totalTokens))
                synchronized(taskLock) { isTaskRunning = false }
                // 显示悬浮窗成功状态
                FloatingCircleManager.setSuccessState()

                // 学习模板（异步，不阻塞响应）
                if (toolCallRecords.isNotEmpty()) {
                    try {
                        val learnedTemplate = WorkflowTemplateManager.learnFromExecution(
                            userPrompt = prompt,
                            toolCalls = toolCallRecords,
                            appName = detectedAppName,
                            success = true
                        )
                        if (learnedTemplate != null) {
                            XLog.i(TAG, "Learned template: ${learnedTemplate.name}")
                        }
                    } catch (e: Exception) {
                        XLog.w(TAG, "Failed to learn template: ${e.message}")
                    }
                }

                resultLatch.countDown()
            }

            override fun onError(round: Int, error: Exception, totalTokens: Int) {
                XLog.e(TAG, "Task error: ${error.message}")
                resultRef.set(TaskExecuteResult(success = false, error = error.message ?: "Unknown error", rounds = round, tokens = totalTokens))
                synchronized(taskLock) { isTaskRunning = false }
                // 显示悬浮窗错误状态
                FloatingCircleManager.setErrorState()
                resultLatch.countDown()
            }

            override fun onSystemDialogBlocked(round: Int, totalTokens: Int) {
                XLog.w(TAG, "System dialog blocked")
                resultRef.set(TaskExecuteResult(success = false, error = "System dialog blocked the screen", rounds = round, tokens = totalTokens))
                synchronized(taskLock) { isTaskRunning = false }
                // 显示悬浮窗错误状态
                FloatingCircleManager.setErrorState()
                resultLatch.countDown()
            }
        })

        // 等待任务完成（最长 120 秒）
        try {
            val completed = resultLatch.await(120, TimeUnit.SECONDS)
            if (!completed) {
                XLog.w(TAG, "Task timeout, cancelling")
                agentService?.cancel()
                synchronized(taskLock) { isTaskRunning = false }
                return jsonResponse(NanoHTTPD.Response.Status.OK, false, null, "Task timeout (120s)")
            }
        } catch (e: InterruptedException) {
            XLog.e(TAG, "Task interrupted", e)
            agentService?.cancel()
            synchronized(taskLock) { isTaskRunning = false }
            return jsonResponse(NanoHTTPD.Response.Status.OK, false, null, "Task interrupted")
        }

        val result = resultRef.get()
        val data = JsonObject().apply {
            addProperty("success", result.success)
            addProperty("answer", result.answer ?: "")
            addProperty("error", result.error ?: "")
            addProperty("rounds", result.rounds)
            addProperty("tokens", result.tokens)
        }

        return jsonResponse(NanoHTTPD.Response.Status.OK, result.success, gson.toJson(data), null)
    }

    /**
     * 处理取消任务请求
     * POST /api/agent/cancel_task
     */
    fun handleCancelTask(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        synchronized(taskLock) {
            if (!isTaskRunning) {
                return jsonResponse(NanoHTTPD.Response.Status.OK, true, "No task running", null)
            }
        }

        agentService?.cancel()
        synchronized(taskLock) { isTaskRunning = false }

        XLog.i(TAG, "Task cancelled via API")
        return jsonResponse(NanoHTTPD.Response.Status.OK, true, "Task cancelled", null)
    }

    /**
     * 处理获取状态请求
     * GET /api/agent/status
     */
    fun handleGetStatus(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val authError = checkAuth(session)
        if (authError != null) return authError

        val data = JsonObject().apply {
            addProperty("taskRunning", synchronized(taskLock) { isTaskRunning })
            addProperty("agentInitialized", agentService != null)
            addProperty("llmConfigured", KVUtils.hasLlmConfig())
            addProperty("accessibilityRunning", ClawAccessibilityService.getInstance() != null)
        }

        return jsonResponse(NanoHTTPD.Response.Status.OK, true, gson.toJson(data), null)
    }

    private fun initAgentIfNeeded() {
        if (agentService == null) {
            agentService = AgentServiceFactory.create()
            val config = getAgentConfig()
            agentService?.initialize(config)
            XLog.i(TAG, "Agent initialized for API")
        } else {
            // 更新配置
            val config = getAgentConfig()
            agentService?.updateConfig(config)
        }
    }

    private fun getAgentConfig(): AgentConfig {
        var baseUrl = KVUtils.getLlmBaseUrl().trim()
        if (baseUrl.isEmpty()) baseUrl = "https://api.openai.com/v1"
        return AgentConfig.Builder()
            .apiKey(KVUtils.getLlmApiKey())
            .baseUrl(baseUrl)
            .modelName(KVUtils.getLlmModelName())
            .temperature(0.1)
            .maxIterations(60)
            .build()
    }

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

    data class TaskExecuteResult(
        val success: Boolean,
        val answer: String? = null,
        val error: String? = null,
        val rounds: Int = 0,
        val tokens: Int = 0
    )

    /**
     * 从包名获取应用名（常见应用的映射）
     */
    private fun getAppNameFromPackage(packageName: String): String? {
        val appMap = mapOf(
            "com.tencent.mm" to "微信",
            "com.tencent.mobileqq" to "QQ",
            "com.alibaba.android.rimet" to "钉钉",
            "com.ss.android.article.news" to "抖音",
            "com.taobao.taobao" to "淘宝",
            "com.jingdong.app.mall" to "京东",
            "com.sina.weibo" to "微博",
            "com.alibaba.wireless" to "支付宝",
            "com.tencent.qqlive" to "腾讯视频",
            "com.netease.cloudmusic" to "网易云音乐",
            "com.sankuai.meituan" to "美团",
            "com.sankuai.meituan.takeoutnew" to "美团外卖",
            "com.xiaomi.market" to "小米应用商店",
            "com.android.settings" to "设置"
        )
        return appMap[packageName] ?: packageName.split(".").lastOrNull()?.capitalize()
    }
}
