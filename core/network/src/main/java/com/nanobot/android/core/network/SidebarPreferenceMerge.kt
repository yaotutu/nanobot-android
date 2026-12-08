package com.nanobot.android.core.network

import com.nanobot.android.core.model.SidebarStatePayload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** 整对象写入前仅应用本机产生的差异，保留刚读取的其他端偏好和未建模字段。 */
internal fun mergeSidebarPreferences(
    json: Json,
    latest: JsonObject,
    previous: SidebarStatePayload,
    proposed: SidebarStatePayload,
    removeSessionKey: String?,
): JsonObject {
    val serializer = SidebarStatePayload.serializer()
    val fullJson = Json(json) { encodeDefaults = true }
    val before = fullJson.encodeToJsonElement(serializer, previous).jsonObject - "archived_keys" - "updated_at"
    val after = fullJson.encodeToJsonElement(serializer, proposed).jsonObject - "archived_keys" - "updated_at"
    val updated = latest.toMutableMap()
    after.forEach { (field, value) ->
        val old = before[field]
        if (old == value) return@forEach
        if (old is JsonObject && value is JsonObject) {
            val remote = (updated[field] as? JsonObject).orEmpty().toMutableMap()
            (old.keys + value.keys).forEach { key ->
                if (old[key] != value[key]) value[key]?.let { remote[key] = it } ?: remote.remove(key)
            }
            updated[field] = JsonObject(remote)
        } else if (field == "pinned_keys" && old is JsonArray && value is JsonArray) {
            // 只应用当前设备增删的置顶项，保留其他设备刚写入的会话。
            val remote = (updated[field] as? JsonArray).orEmpty()
            updated[field] = JsonArray(((remote - (old - value).toSet()) + (value - old.toSet())).distinct())
        } else {
            updated[field] = value
        }
    }
    if (removeSessionKey != null) {
        (updated["pinned_keys"] as? JsonArray)?.let { pins ->
            updated["pinned_keys"] = JsonArray(pins.filterNot { it == JsonPrimitive(removeSessionKey) })
        }
        listOf("title_overrides", "tags_by_key").forEach { field ->
            (updated[field] as? JsonObject)?.let { entries -> updated[field] = JsonObject(entries - removeSessionKey) }
        }
    }
    return JsonObject(updated - "archived_keys")
}
