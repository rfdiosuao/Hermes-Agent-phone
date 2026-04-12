package com.apk.claw.android.tool.impl

import com.apk.claw.android.memory.MemoryManager
import com.apk.claw.android.tool.BaseTool
import com.apk.claw.android.tool.ToolParameter
import com.apk.claw.android.tool.ToolResult

/**
 * 保存记忆工具
 * 让Agent可以主动保存重要信息到长期记忆
 */
class SaveMemoryTool : BaseTool() {

    override fun getName(): String = "save_memory"

    override fun getParameters(): List<ToolParameter> = listOf(
        ToolParameter("content", "string", "要保存的记忆内容", true),
        ToolParameter("category", "string", "记忆类型: user_name(用户姓名), preference(偏好，格式key:value), app_usage(常用App), note(备注), fact(事实), event(事件)", true)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val content = requireString(params, "content")
        val category = requireString(params, "category")

        val success = MemoryManager.extractAndSaveMemory(content, category)

        return if (success) {
            val categoryDesc = when (category) {
                "user_name" -> "用户姓名"
                "preference" -> "用户偏好"
                "app_usage" -> "常用App"
                "note" -> "备注"
                "fact" -> "事实记忆"
                "event" -> "事件记忆"
                else -> category
            }
            ToolResult.success("已保存到$categoryDesc: $content")
        } else {
            ToolResult.error("保存失败，请检查category参数是否正确")
        }
    }

    override fun getDescriptionEN(): String = "Save important information to long-term memory. Categories: user_name, preference(key:value), app_usage, note, fact, event."

    override fun getDescriptionCN(): String = "保存重要信息到长期记忆。类型: user_name(用户姓名), preference(偏好，格式key:value), app_usage(常用App), note(备注), fact(事实), event(事件)"
}

/**
 * 查询记忆工具
 * 让Agent可以搜索和回忆之前保存的信息
 */
class RecallMemoryTool : BaseTool() {

    override fun getName(): String = "recall_memory"

    override fun getParameters(): List<ToolParameter> = listOf(
        ToolParameter("query", "string", "搜索关键词，留空则返回所有记忆", false)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val query = optionalString(params, "query", "")

        val profile = MemoryManager.getUserProfile()
        val memories = if (query.isNotEmpty()) {
            MemoryManager.searchLongTermMemories(query)
        } else {
            MemoryManager.getLongTermMemories()
        }

        val sb = StringBuilder()

        // 用户画像
        if (profile.name != null || profile.preferences.isNotEmpty()) {
            sb.append("【用户信息】\n")
            profile.name?.let { sb.append("姓名: $it\n") }
            if (profile.preferences.isNotEmpty()) {
                sb.append("偏好:\n")
                profile.preferences.forEach { (k, v) -> sb.append("  $k: $v\n") }
            }
            if (profile.frequentApps.isNotEmpty()) {
                sb.append("常用App: ${profile.frequentApps.joinToString(", ")}\n")
            }
            if (profile.notes.isNotEmpty()) {
                sb.append("备注:\n")
                profile.notes.forEach { sb.append("  - $it\n") }
            }
            sb.append("\n")
        }

        // 长期记忆
        if (memories.isNotEmpty()) {
            sb.append("【长期记忆】\n")
            memories.take(20).forEach { mem ->
                val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(mem.timestamp))
                sb.append("[$time] ${mem.content}\n")
            }
        }

        return if (sb.isNotEmpty()) {
            ToolResult.success(sb.toString())
        } else {
            ToolResult.success("暂无记忆")
        }
    }

    override fun getDescriptionEN(): String = "Search and recall saved memories. Leave query empty to list all memories."

    override fun getDescriptionCN(): String = "搜索和回忆已保存的记忆。query留空则返回所有记忆"
}

/**
 * 清除记忆工具
 */
class ClearMemoryTool : BaseTool() {

    override fun getName(): String = "clear_memory"

    override fun getParameters(): List<ToolParameter> = listOf(
        ToolParameter("type", "string", "要清除的记忆类型: all(全部), session(仅会话), long_term(仅长期记忆)", true)
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        val type = requireString(params, "type")

        when (type) {
            "all" -> {
                MemoryManager.clearAll()
                return ToolResult.success("已清除所有记忆")
            }
            "session" -> {
                MemoryManager.clearSessionHistory()
                return ToolResult.success("已清除会话历史")
            }
            "long_term" -> {
                MemoryManager.clearLongTermMemories()
                return ToolResult.success("已清除长期记忆")
            }
            else -> return ToolResult.error("未知的记忆类型: $type")
        }
    }

    override fun getDescriptionEN(): String = "Clear memories. Type: all, session, long_term"

    override fun getDescriptionCN(): String = "清除记忆。类型: all(全部), session(仅会话), long_term(仅长期记忆)"
}