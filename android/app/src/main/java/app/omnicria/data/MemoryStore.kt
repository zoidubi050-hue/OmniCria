package app.omnicria.data

import android.content.Context
import org.json.JSONArray

class MemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("omnicria_memory_v2", Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<String> {
        val raw = prefs.getString("items", "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    array.optString(i).trim().takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(value: String) {
        val clean = value.trim().take(1200)
        require(clean.isNotBlank()) { "Escreva uma informação para guardar." }
        val items = (list() + clean).distinct().takeLast(100)
        val array = JSONArray()
        items.forEach(array::put)
        prefs.edit().putString("items", array.toString()).apply()
    }

    @Synchronized
    fun remove(value: String) {
        val array = JSONArray()
        list().filterNot { it == value }.forEach(array::put)
        prefs.edit().putString("items", array.toString()).apply()
    }
}
