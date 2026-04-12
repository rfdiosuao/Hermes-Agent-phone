package com.apk.claw.android.workflow

import android.content.Context
import com.apk.claw.android.ClawApplication
import com.apk.claw.android.tool.ToolRegistry
import com.apk.claw.android.tool.ToolResult
import com.apk.claw.android.utils.XLog
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 工作流模板管理器
 * 负责：模板保存、加载、匹配、执行、学习
 */
object WorkflowTemplateManager {

    private const val TAG = "WorkflowTemplateManager"
    private const val TEMPLATE_DIR = "workflow_templates"
    private const val INDEX_FILE = "template_index.json"

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    // 模板缓存
    private val templates = ConcurrentHashMap<String, WorkflowTemplate>()

    // 是否已初始化
    private var initialized = false

    /**
     * 初始化，加载所有模板
     */
    fun initialize() {
        if (initialized) return

        val app = ClawApplication.instance
        val templateDir = File(app.filesDir, TEMPLATE_DIR)
        if (!templateDir.exists()) {
            templateDir.mkdirs()
        }

        // 加载索引文件
        val indexFile = File(templateDir, INDEX_FILE)
        if (indexFile.exists()) {
            try {
                val indexJson = indexFile.readText()
                val templateList: List<WorkflowTemplate> = gson.fromJson(indexJson,
                    object : TypeToken<List<WorkflowTemplate>>() {}.type)
                templateList.forEach { t ->
                    templates[t.id] = t
                }
                XLog.i(TAG, "Loaded ${templates.size} workflow templates")
            } catch (e: Exception) {
                XLog.e(TAG, "Failed to load template index", e)
            }
        }

        initialized = true
    }

    /**
     * 保存模板到磁盘
     */
    private fun saveTemplates() {
        val app = ClawApplication.instance
        val templateDir = File(app.filesDir, TEMPLATE_DIR)
        if (!templateDir.exists()) {
            templateDir.mkdirs()
        }

        val indexFile = File(templateDir, INDEX_FILE)
        try {
            val templateList = templates.values.toList()
            indexFile.writeText(gson.toJson(templateList))
            XLog.d(TAG, "Saved ${templateList.size} templates to disk")
        } catch (e: Exception) {
            XLog.e(TAG, "Failed to save templates", e)
        }
    }

    // ==================== 模板匹配 ====================

    /**
     * 为任务匹配最适合的模板
     * @param userPrompt 用户任务描述
     * @return 匹配的模板，或 null 如果没有匹配
     */
    fun matchTemplate(userPrompt: String): WorkflowTemplate? {
        initialize()

        if (templates.isEmpty()) return null

        // 关键词匹配（不使用lowercase，直接匹配中文）
        val scoredTemplates = templates.values.mapNotNull { template ->
            val score = calculateMatchScore(template, userPrompt)
            if (score > 0.5f) {
                Pair(template, score)
            } else {
                null
            }
        }.sortedByDescending { it.second }

        // 返回得分最高的模板（且成功率 > 50%）
        val bestMatch = scoredTemplates.firstOrNull()
        if (bestMatch != null && bestMatch.first.successRate() >= 0.5f) {
            XLog.i(TAG, "Template matched: ${bestMatch.first.name}, score=${bestMatch.second}")
            return bestMatch.first
        }

        return null
    }

    /**
     * 计算模板与任务的匹配分数
     * 注意：中文没有大小写概念，直接匹配
     */
    private fun calculateMatchScore(template: WorkflowTemplate, prompt: String): Float {
        var score = 0f

        // 1. 任务模式匹配（正则，忽略大小写对英文有效）
        try {
            if (Regex(template.taskPattern, RegexOption.IGNORE_CASE).containsMatchIn(prompt)) {
                score += 0.6f
            }
        } catch (e: Exception) {
            // 正则无效，跳过
        }

        // 2. 关键词匹配（直接匹配，中文不转小写）
        val keywordMatches = template.keywords.count { keyword ->
            prompt.contains(keyword)  // 直接匹配，中文关键词无需lowercase
        }
        if (template.keywords.isNotEmpty()) {
            score += (keywordMatches.toFloat() / template.keywords.size) * 0.3f
        }

        // 3. 应用名匹配（直接匹配）
        if (template.appName != null) {
            if (prompt.contains(template.appName)) {
                score += 0.1f
            }
        }

        return score
    }

    // ==================== 模板执行 ====================

    /**
     * 执行模板
     * @param template 模板
     * @param params 实际参数（替换模板中的占位符）
     * @return 执行结果
     */
    fun executeTemplate(
        template: WorkflowTemplate,
        params: Map<String, String> = emptyMap()
    ): TemplateExecutionResult {
        initialize()

        val startTime = System.currentTimeMillis()
        var stepsExecuted = 0

        XLog.i(TAG, "Executing template: ${template.name}, steps=${template.steps.size}")

        try {
            for (step in template.steps) {
                // 替换参数占位符
                val actualParams = resolveParams(step.paramsTemplate, params)

                XLog.d(TAG, "Step ${stepsExecuted + 1}: ${step.toolName}(${actualParams})")

                // 执行工具
                var result: ToolResult
                var retryCount = 0

                do {
                    result = ToolRegistry.executeTool(step.toolName, actualParams)

                    if (!result.isSuccess && step.failureHandling != null && retryCount < step.failureHandling.maxRetries) {
                        retryCount++
                        XLog.w(TAG, "Step failed, retry $retryCount/${step.failureHandling.maxRetries}")
                        Thread.sleep(step.failureHandling.retryDelay.toLong())
                    } else {
                        break
                    }
                } while (true)

                // 验证步骤失败 → 尝试后备步骤
                if (!result.isSuccess && step.isVerification && step.failureHandling?.fallbackSteps != null) {
                    XLog.w(TAG, "Verification failed, trying fallback steps")
                    for (fallbackStep in step.failureHandling.fallbackSteps) {
                        val fallbackParams = resolveParams(fallbackStep.paramsTemplate, params)
                        val fallbackResult = ToolRegistry.executeTool(fallbackStep.toolName, fallbackParams)
                        if (fallbackResult.isSuccess) {
                            result = fallbackResult
                            break
                        }
                    }
                }

                // 步骤失败
                if (!result.isSuccess) {
                    XLog.e(TAG, "Step failed: ${step.toolName}, error=${result.error}")
                    updateTemplateStats(template.id, false)
                    return TemplateExecutionResult(
                        success = false,
                        templateId = template.id,
                        stepsExecuted = stepsExecuted,
                        stepsTotal = template.steps.size,
                        errorMessage = "Step ${stepsExecuted + 1} (${step.toolName}) failed: ${result.error}",
                        executionTimeMs = System.currentTimeMillis() - startTime
                    )
                }

                stepsExecuted++

                // 等待
                if (step.waitFor > 0) {
                    Thread.sleep(step.waitFor.toLong())
                }
            }

            // 全部成功
            updateTemplateStats(template.id, true)
            XLog.i(TAG, "Template executed successfully: ${template.name}")

            return TemplateExecutionResult(
                success = true,
                templateId = template.id,
                stepsExecuted = stepsExecuted,
                stepsTotal = template.steps.size,
                executionTimeMs = System.currentTimeMillis() - startTime
            )

        } catch (e: Exception) {
            XLog.e(TAG, "Template execution error", e)
            updateTemplateStats(template.id, false)
            return TemplateExecutionResult(
                success = false,
                templateId = template.id,
                stepsExecuted = stepsExecuted,
                stepsTotal = template.steps.size,
                errorMessage = e.message ?: "Unknown error",
                executionTimeMs = System.currentTimeMillis() - startTime
            )
        }
    }

    /**
     * 解析参数，替换占位符
     * 占位符格式: ${param_name}
     */
    private fun resolveParams(
        paramsTemplate: Map<String, Any>,
        actualParams: Map<String, String>
    ): Map<String, Any> {
        return paramsTemplate.mapValues { (_, value) ->
            when (value) {
                is String -> {
                    // 替换占位符
                    var resolved: String = value
                    actualParams.forEach { (key, actualValue) ->
                        resolved = resolved.replace("\${$key}", actualValue)
                    }
                    // 如果还有未替换的占位符，尝试智能推断
                    if (resolved.contains("\${")) {
                        resolved = smartResolvePlaceholder(resolved, actualParams)
                    }
                    resolved
                }
                is Number -> value
                is Boolean -> value
                else -> value
            }
        }
    }

    /**
     * 智能推断占位符值（简单实现）
     */
    private fun smartResolvePlaceholder(template: String, params: Map<String, String>): String {
        // 常见占位符的默认值
        return template
            .replace("\${contact_name}", params["contact_name"] ?: params["target"] ?: "")
            .replace("\${message}", params["message"] ?: params["content"] ?: "")
            .replace("\${keyword}", params["keyword"] ?: params["query"] ?: "")
            .replace("\${app}", params["app"] ?: params["app_name"] ?: "")
    }

    /**
     * 更新模板统计
     */
    private fun updateTemplateStats(templateId: String, success: Boolean) {
        val template = templates[templateId]
        if (template != null) {
            val updated = template.copy(
                lastUsedAt = System.currentTimeMillis(),
                successCount = if (success) template.successCount + 1 else template.successCount,
                failCount = if (!success) template.failCount + 1 else template.failCount
            )
            templates[templateId] = updated
            saveTemplates()
        }
    }

    // ==================== 模板管理 ====================

    /**
     * 创建新模板
     */
    fun createTemplate(
        name: String,
        description: String,
        taskPattern: String,
        keywords: List<String>,
        appName: String?,
        steps: List<WorkflowTemplate.WorkflowStep>
    ): WorkflowTemplate {
        initialize()

        val template = WorkflowTemplate(
            id = UUID.randomUUID().toString(),
            name = name,
            description = description,
            taskPattern = taskPattern,
            keywords = keywords,
            appName = appName,
            steps = steps,
            createdAt = System.currentTimeMillis(),
            lastUsedAt = 0,
            successCount = 0,
            failCount = 0
        )

        templates[template.id] = template
        saveTemplates()

        XLog.i(TAG, "Created template: $name, id=${template.id}")
        return template
    }

    /**
     * 删除模板
     */
    fun deleteTemplate(templateId: String): Boolean {
        initialize()

        val removed = templates.remove(templateId)
        if (removed != null) {
            saveTemplates()
            XLog.i(TAG, "Deleted template: ${removed.name}")
            return true
        }
        return false
    }

    /**
     * 获取所有模板
     */
    fun getAllTemplates(): List<WorkflowTemplate> {
        initialize()
        return templates.values.toList().sortedByDescending { it.successCount }
    }

    /**
     * 获取模板
     */
    fun getTemplate(templateId: String): WorkflowTemplate? {
        initialize()
        return templates[templateId]
    }

    /**
     * 清空所有模板
     */
    fun clearAllTemplates() {
        templates.clear()
        saveTemplates()
        XLog.i(TAG, "Cleared all templates")
    }

    // ==================== 模板学习 ====================

    /**
     * 从成功的Agent执行中学习模板
     * @param userPrompt 用户原始任务
     * @param toolCalls 工具调用历史
     * @param appName 目标应用名
     */
    fun learnFromExecution(
        userPrompt: String,
        toolCalls: List<ToolCallRecord>,
        appName: String?,
        success: Boolean
    ): WorkflowTemplate? {
        if (!success || toolCalls.isEmpty()) return null

        initialize()

        // 提取关键词
        val keywords = extractKeywords(userPrompt)

        // 生成任务模式（简化版）
        val taskPattern = generateTaskPattern(userPrompt, appName)

        // 转换工具调用为步骤
        val steps = toolCalls.map { call ->
            WorkflowTemplate.WorkflowStep(
                toolName = call.toolName,
                paramsTemplate = call.params,
                description = call.description ?: call.toolName,
                waitFor = call.waitFor,
                isVerification = call.isVerification,
                failureHandling = null
            )
        }

        // 检查是否已有相似模板
        val existing = findSimilarTemplate(taskPattern, keywords)
        if (existing != null) {
            // 已存在，更新统计而非新建
            XLog.i(TAG, "Similar template exists: ${existing.name}, skipping creation")
            return existing
        }

        // 创建新模板
        val name = generateTemplateName(userPrompt, appName)
        val template = createTemplate(
            name = name,
            description = "从任务 \"$userPrompt\" 学习生成",
            taskPattern = taskPattern,
            keywords = keywords,
            appName = appName,
            steps = steps
        )

        // 标记首次成功
        updateTemplateStats(template.id, true)

        XLog.i(TAG, "Learned template from execution: $name")
        return template
    }

    /**
     * 提取关键词
     */
    private fun extractKeywords(prompt: String): List<String> {
        val commonKeywords = listOf(
            "微信", "qq", "支付宝", "淘宝", "抖音", "微博", "美团",
            "发消息", "发送", "搜索", "打开", "查找", "联系人",
            "wechat", "message", "search", "open", "find", "contact"
        )
        return commonKeywords.filter { keyword ->
            prompt.lowercase().contains(keyword.lowercase())
        }
    }

    /**
     * 生成任务模式
     */
    private fun generateTaskPattern(prompt: String, appName: String?): String {
        val app = appName?.lowercase() ?: ""
        val promptLower = prompt.lowercase()

        // 常见模式
        if (promptLower.contains("发消息") || promptLower.contains("发送消息")) {
            return if (app.isNotEmpty()) "$app.*发消息" else ".*发消息"
        }
        if (promptLower.contains("搜索")) {
            return if (app.isNotEmpty()) "$app.*搜索" else ".*搜索"
        }
        if (promptLower.contains("打开")) {
            return if (app.isNotEmpty()) "打开$app" else "打开.*"
        }

        // 通用模式：取前几个关键词
        val words = prompt.split(" ", ",", "，", "。", "!", "！").filter { it.isNotBlank() }
        return if (words.isNotEmpty()) words.take(3).joinToString(".*") else prompt.take(20)
    }

    /**
     * 生成模板名称
     */
    private fun generateTemplateName(prompt: String, appName: String?): String {
        val app = appName ?: ""
        val shortPrompt = if (prompt.length > 30) prompt.take(30) + "..." else prompt
        return "$app - $shortPrompt"
    }

    /**
     * 查找相似模板
     */
    private fun findSimilarTemplate(taskPattern: String, keywords: List<String>): WorkflowTemplate? {
        return templates.values.find { template ->
            // 任务模式相似度 > 80%
            val patternSimilarity = calculatePatternSimilarity(template.taskPattern, taskPattern)
            // 关键词重叠 > 50%
            val keywordOverlap = if (keywords.isEmpty() || template.keywords.isEmpty()) 0f
            else keywords.count { template.keywords.contains(it) }.toFloat() / keywords.size

            patternSimilarity > 0.8f || keywordOverlap > 0.5f
        }
    }

    /**
     * 计算模式相似度（简单实现）
     */
    private fun calculatePatternSimilarity(pattern1: String, pattern2: String): Float {
        if (pattern1 == pattern2) return 1f
        if (pattern1.contains(pattern2) || pattern2.contains(pattern1)) return 0.8f

        val commonChars = pattern1.chars().filter { pattern2.contains(it.toChar()) }.count()
        val maxLen = maxOf(pattern1.length, pattern2.length)
        return if (maxLen == 0) 0f else commonChars.toFloat() / maxLen
    }

    /**
     * 工具调用记录（用于学习）
     */
    data class ToolCallRecord(
        val toolName: String,
        val params: Map<String, Any>,
        val description: String? = null,
        val waitFor: Int = 500,
        val isVerification: Boolean = false
    )
}