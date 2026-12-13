package com.example.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MEMORY_PREFS_NAME = "musaedi_memory"
private const val KEY_FACTS = "facts"
private const val MAX_MEMORY_FACTS = 200
const val CORRECTION_TAG = "تصحيح"

data class MemoryFact(
    val text: String,
    val date: String,
    val tag: String = ""
)

class MemoryStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        MEMORY_PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun list(): List<MemoryFact> = synchronized(LOCK) {
        readInternal()
    }

    fun addAll(facts: List<String>) {
        if (facts.isEmpty()) return
        synchronized(LOCK) {
            val current = readInternal().toMutableList()
            val seenLower = current.mapTo(HashSet()) { it.text.lowercase(Locale.ROOT) }
            val today = dateFormatter.format(Date())

            var changed = false
            for (raw in facts) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                val key = trimmed.lowercase(Locale.ROOT)
                if (seenLower.add(key)) {
                    current.add(MemoryFact(text = trimmed, date = today))
                    changed = true
                }
            }

            if (changed) {
                val capped = if (current.size > MAX_MEMORY_FACTS) {
                    current.takeLast(MAX_MEMORY_FACTS)
                } else {
                    current
                }
                writeInternal(capped)
            }
        }
    }

    fun addTagged(text: String, tag: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val cleanTag = tag.trim()
        synchronized(LOCK) {
            val current = readInternal().toMutableList()
            val lower = trimmed.lowercase(Locale.ROOT)
            val today = dateFormatter.format(Date())

            val existingIdx = current.indexOfFirst { it.text.lowercase(Locale.ROOT) == lower }
            if (existingIdx >= 0) {
                val existing = current[existingIdx]
                if (existing.tag != cleanTag) {
                    current[existingIdx] = existing.copy(date = today, tag = cleanTag)
                    writeInternal(current)
                }
                return
            }

            current.add(MemoryFact(text = trimmed, date = today, tag = cleanTag))
            val capped = if (current.size > MAX_MEMORY_FACTS) {
                current.takeLast(MAX_MEMORY_FACTS)
            } else {
                current
            }
            writeInternal(capped)
        }
    }

    fun removeAt(index: Int) {
        synchronized(LOCK) {
            val current = readInternal().toMutableList()
            if (index !in current.indices) return
            current.removeAt(index)
            writeInternal(current)
        }
    }

    fun clearAll() {
        synchronized(LOCK) {
            prefs.edit().remove(KEY_FACTS).commit()
        }
    }

    private fun readInternal(): List<MemoryFact> {
        val raw = prefs.getString(KEY_FACTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<MemoryFact>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("text").trim()
                val date = obj.optString("date").trim()
                val tag = obj.optString("tag", "").trim()
                if (text.isNotEmpty()) {
                    result.add(MemoryFact(text = text, date = date, tag = tag))
                }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeInternal(items: List<MemoryFact>) {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
                .put("text", item.text)
                .put("date", item.date)
            if (item.tag.isNotEmpty()) {
                obj.put("tag", item.tag)
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_FACTS, arr.toString()).commit()
    }

    companion object {
        private val LOCK = Any()
    }
}
