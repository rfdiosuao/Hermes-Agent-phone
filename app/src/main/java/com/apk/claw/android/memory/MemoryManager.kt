package com.apk.claw.android.memory

import com.apk.claw.android.utils.KVUtils
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 记忆管理器
 *
 * 支持三种记忆类型：
 * 1. 用户偏好记忆 - 长期存储用户姓名、偏好、常用App等
 * 2. 长期记忆存储 - 存储重要事实和事件，可被后续任务查询
 * 3. 会话上下文 - 记住最近N轮对话
 */
object MemoryManager {

    private const val TAG = "MemoryManager"
    private val GSON = Gson()
    private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    // ==================== 用户偏好记忆 ====================

    /**
     * 用户偏好数据结构
     */
    data class UserProfile(
        val name: String? = null,           // 用户姓名
        val preferences: Map<String, String> = emptyMap(),  // 偏好设置
        val frequentApps: List<String> = emptyList(),       // 常用App
        val notes: List<String> = emptyList()               // 用户备注
    )

    /**
     * 获取用户画像
     */
    fun getUserProfile(): UserProfile {
        val json = KVUtils.getMemoryUserProfile()
        return if (json.isNotEmpty()) {
            try { GSON.fromJson(json, UserProfile::class.java) } catch (_: Exception) { UserProfile() }
        } else {
            UserProfile()
        }
    }

    /**
     * 保存用户画像
     */
    fun saveUserProfile(profile: UserProfile) {
        KVUtils.setMemoryUserProfile(GSON.toJson(profile))
    }

    /**
     * 更新用户姓名
     */
    fun setUserName(name: String) {
        val profile = getUserProfile()
        saveUserProfile(profile.copy(name = name))
    }

    /**
     * 添加用户偏好
     */
    fun addPreference(key: String, value: String) {
        val profile = getUserProfile()
        val newPrefs = profile.preferences.toMutableMap()
        newPrefs[key] = value
        saveUserProfile(profile.copy(preferences = newPrefs))
    }

    /**
     * 记录常用App
     */
    fun addFrequentApp(appName: String) {
        val profile = getUserProfile()
        val apps = profile.frequentApps.toMutableList()
        if (!apps.contains(appName)) {
            apps.add(0, appName)
            // 最多保留10个常用App
            if (apps.size > 10) apps.removeAt(apps.size - 1)
            saveUserProfile(profile.copy(frequentApps = apps))
        }
    }

    /**
     * 添加用户备注
     */
    fun addUserNote(note: String) {
        val profile = getUserProfile()
        val notes = profile.notes.toMutableList()
        notes.add(0, note)
        // 最多保留20条备注
        if (notes.size > 20) notes.removeAt(notes.size - 1)
        saveUserProfile(profile.copy(notes = notes))
    }

    // ==================== 长期记忆存储 ====================

    /**
     * 记忆条目
     */
    data class MemoryEntry(
        val id: String,                      // 唯一ID
        val content: String,                 // 记忆内容
        val category: String,                // 分类：fact/event/preference
        val timestamp: Long,                 // 时间戳
        val importance: Int = 1              // 重要性 1-5
    )

    /**
     * 获取所有长期记忆
     */
    fun getLongTermMemories(): List<MemoryEntry> {
        val json = KVUtils.getMemoryLongTerm()
        return if (json.isNotEmpty()) {
            try { GSON.fromJson(json, object : TypeToken<List<MemoryEntry>>() {}.type) } catch (_: Exception) { emptyList() }
        } else {
            emptyList()
        }
    }

    /**
     * 保存长期记忆
     */
    fun saveLongTermMemories(memories: List<MemoryEntry>) {
        KVUtils.setMemoryLongTerm(GSON.toJson(memories))
    }

    /**
     * 添加一条长期记忆
     */
    fun addLongTermMemory(content: String, category: String = "fact", importance: Int = 1): Boolean {
        val memories = getLongTermMemories().toMutableList()

        // 检查是否已存在相似内容
        if (memories.any { it.content == content }) {
            return false
        }

        val entry = MemoryEntry(
            id = System.currentTimeMillis().toString(),
            content = content,
            category = category,
            timestamp = System.currentTimeMillis(),
            importance = importance
        )
        memories.add(0, entry)

        // 最多保留100条记忆
        if (memories.size > 100) {
            // 按重要性排序，删除最不重要的
            memories.sortByDescending { it.importance }
            while (memories.size > 100) {
                memories.removeAt(memories.size - 1)
            }
        }

        saveLongTermMemories(memories)
        return true
    }

    /**
     * 删除长期记忆
     */
    fun deleteLongTermMemory(id: String) {
        val memories = getLongTermMemories().filter { it.id != id }
        saveLongTermMemories(memories)
    }

    /**
     * 搜索长期记忆
     */
    fun searchLongTermMemories(query: String): List<MemoryEntry> {
        return getLongTermMemories().filter {
            it.content.contains(query, ignoreCase = true)
        }
    }

    /**
     * 清空长期记忆
     */
    fun clearLongTermMemories() {
        saveLongTermMemories(emptyList())
    }

    // ==================== 会话上下文 ====================

    /**
     * 会话消息
     */
    data class SessionMessage(
        val role: String,        // user / assistant
        val content: String,
        val timestamp: Long,
        val summary: String? = null  // 摘要（用于长消息）
    )

    /**
     * 获取会话历史
     */
    fun getSessionHistory(): List<SessionMessage> {
        val json = KVUtils.getMemorySession()
        return if (json.isNotEmpty()) {
            try { GSON.fromJson(json, object : TypeToken<List<SessionMessage>>() {}.type) } catch (_: Exception) { emptyList() }
        } else {
            emptyList()
        }
    }

    /**
     * 添加会话消息
     */
    fun addSessionMessage(role: String, content: String, summary: String? = null) {
        val history = getSessionHistory().toMutableList()

        // 如果内容过长，生成摘要
        val finalSummary = summary ?: if (content.length > 500) {
            content.take(200) + "..."
        } else null

        history.add(SessionMessage(
            role = role,
            content = if (content.length > 1000) content.take(500) + "..." else content,
            timestamp = System.currentTimeMillis(),
            summary = finalSummary
        ))

        // 保留最近20轮对话（40条消息）
        while (history.size > 40) {
            history.removeAt(0)
        }

        KVUtils.setMemorySession(GSON.toJson(history))
    }

    /**
     * 清空会话历史
     */
    fun clearSessionHistory() {
        KVUtils.setMemorySession("[]")
    }

    // ==================== 构建系统提示词注入 ====================

    /**
     * 构建记忆上下文，注入到系统提示词
     */
    fun buildMemoryContext(): String {
        val sb = StringBuilder()

        // 用户画像
        val profile = getUserProfile()
        if (profile.name != null || profile.preferences.isNotEmpty() || profile.frequentApps.isNotEmpty()) {
            sb.append("\n\n## 用户信息\n")
            profile.name?.let { sb.append("- 用户姓名: $it\n") }
            if (profile.preferences.isNotEmpty()) {
                sb.append("- 用户偏好:\n")
                profile.preferences.forEach { (k, v) -> sb.append("  - $k: $v\n") }
            }
            if (profile.frequentApps.isNotEmpty()) {
                sb.append("- 常用App: ${profile.frequentApps.take(5).joinToString(", ")}\n")
            }
            if (profile.notes.isNotEmpty()) {
                sb.append("- 备注:\n")
                profile.notes.take(5).forEach { sb.append("  - $it\n") }
            }
        }

        // 长期记忆（最近的5条重要记忆）
        val memories = getLongTermMemories().sortedByDescending { it.importance }.take(5)
        if (memories.isNotEmpty()) {
            sb.append("\n## 重要记忆\n")
            memories.forEach { mem ->
                val time = DATE_FORMAT.format(Date(mem.timestamp))
                sb.append("- [$time] ${mem.content}\n")
            }
        }

        // 最近会话摘要
        val sessionHistory = getSessionHistory().takeLast(6)
        if (sessionHistory.isNotEmpty()) {
            sb.append("\n## 最近对话\n")
            sessionHistory.forEach { msg ->
                val role = if (msg.role == "user") "用户" else "助手"
                val content = msg.summary ?: msg.content.take(100)
                sb.append("- $role: $content\n")
            }
        }

        return if (sb.isNotEmpty()) {
            "\n\n# 记忆上下文（以下信息来自历史记忆，可在需要时参考）$sb"
        } else {
            ""
        }
    }

    // ==================== 从任务中提取记忆 ====================

    /**
     * 从任务结果中提取并保存记忆
     * 由 LLM 通过 save_memory 工具调用
     */
    fun extractAndSaveMemory(content: String, category: String): Boolean {
        return when (category) {
            "user_name" -> {
                setUserName(content)
                true
            }
            "preference" -> {
                // 格式: "key:value"
                val parts = content.split(":", limit = 2)
                if (parts.size == 2) {
                    addPreference(parts[0].trim(), parts[1].trim())
                    true
                } else false
            }
            "app_usage" -> {
                addFrequentApp(content)
                true
            }
            "note" -> {
                addUserNote(content)
                true
            }
            "fact", "event" -> {
                addLongTermMemory(content, category)
                true
            }
            else -> false
        }
    }

    // ==================== 统计与调试 ====================

    /**
     * 获取记忆统计信息
     */
    fun getStats(): Map<String, Any> {
        val profile = getUserProfile()
        val memories = getLongTermMemories()
        val sessions = getSessionHistory()

        return mapOf(
            "hasUserName" to (profile.name != null),
            "preferenceCount" to profile.preferences.size,
            "frequentAppCount" to profile.frequentApps.size,
            "noteCount" to profile.notes.size,
            "longTermMemoryCount" to memories.size,
            "sessionMessageCount" to sessions.size
        )
    }

    /**
     * 清空所有记忆
     */
    fun clearAll() {
        saveUserProfile(UserProfile())
        saveLongTermMemories(emptyList())
        clearSessionHistory()
    }
}