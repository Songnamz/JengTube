package xyz.jeng.jengtube.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A channel in a group. [id] is the "UC…" channel id. */
data class GroupChannel(val id: String, val name: String, val avatarUrl: String?) {
    val url get() = "https://www.youtube.com/channel/$id"
}

data class ChannelGroup(val id: String, val name: String, val channels: List<GroupChannel>) {
    fun contains(channelId: String) = channels.any { it.id == channelId }
}

/**
 * Your own channel groups ("Thai", "Tech", "Music"…), each with its own feed in Subscriptions.
 * Kept on the phone and needing no Google account: any channel can go in a group, subscribed or not.
 */
class ChannelGroups(context: Context) {
    private val prefs = context.getSharedPreferences("channel_groups", Context.MODE_PRIVATE)
    private val _groups = MutableStateFlow(load())
    val groups: StateFlow<List<ChannelGroup>> = _groups.asStateFlow()

    fun create(name: String, first: GroupChannel? = null): ChannelGroup {
        val group = ChannelGroup(System.currentTimeMillis().toString(36), name.trim(), listOfNotNull(first))
        update { it + group }
        return group
    }

    fun rename(groupId: String, name: String) = update { list ->
        list.map { if (it.id == groupId) it.copy(name = name.trim()) else it }
    }

    fun delete(groupId: String) = update { list -> list.filterNot { it.id == groupId } }

    /** Puts [channel] in the group, or takes it out. */
    fun setMember(groupId: String, channel: GroupChannel, member: Boolean) = update { list ->
        list.map { g ->
            if (g.id != groupId) g
            else if (member) g.copy(channels = g.channels.filterNot { it.id == channel.id } + channel)
            else g.copy(channels = g.channels.filterNot { it.id == channel.id })
        }
    }

    fun exportJson(): String = toJson(_groups.value)

    /** Adds a backup's groups: same-named groups are merged. Returns how many channels were added. */
    fun importJson(json: String): Int {
        var added = 0
        update { list ->
            val result = list.toMutableList()
            for (g in fromJson(json)) {
                val i = result.indexOfFirst { it.name.equals(g.name, ignoreCase = true) }
                if (i < 0) {
                    result += g
                    added += g.channels.size
                } else {
                    val existing = result[i]
                    val newOnes = g.channels.filter { c -> !existing.contains(c.id) }
                    added += newOnes.size
                    result[i] = existing.copy(channels = existing.channels + newOnes)
                }
            }
            result
        }
        return added
    }

    private fun update(change: (List<ChannelGroup>) -> List<ChannelGroup>) {
        val value = change(_groups.value).filter { it.name.isNotBlank() }
        _groups.value = value
        prefs.edit().putString(KEY, toJson(value)).apply()
    }

    private fun load(): List<ChannelGroup> =
        prefs.getString(KEY, null)?.let { runCatching { fromJson(it) }.getOrNull() }.orEmpty()

    private fun toJson(list: List<ChannelGroup>): String = JSONArray().apply {
        list.forEach { g ->
            put(JSONObject()
                .put("id", g.id)
                .put("name", g.name)
                .put("channels", JSONArray().apply {
                    g.channels.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatarUrl)) }
                }))
        }
    }.toString()

    private fun fromJson(json: String): List<ChannelGroup> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val channels = o.optJSONArray("channels")?.let { c ->
                (0 until c.length()).mapNotNull { j ->
                    val co = c.optJSONObject(j) ?: return@mapNotNull null
                    val id = co.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    GroupChannel(id, co.optString("name"), co.optString("avatar").takeIf { it.isNotEmpty() && !co.isNull("avatar") })
                }
            }.orEmpty()
            ChannelGroup(o.optString("id").ifEmpty { "g$i" }, o.optString("name"), channels)
        }
    }

    private companion object {
        const val KEY = "v1"
    }
}
