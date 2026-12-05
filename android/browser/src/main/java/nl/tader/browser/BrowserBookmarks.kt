package nl.tader.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class Bookmark(val url: String, val title: String)

internal class BrowserBookmarks(context: Context) {
 private val prefs = context.getSharedPreferences("browser-bookmarks", Context.MODE_PRIVATE)
 fun all(): List<Bookmark> = try {
  val rows = JSONArray(prefs.getString("items", "[]"))
  (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { o ->
   val url = o.optString("url"); val title = o.optString("title")
   if (url.startsWith("https://") || url.startsWith("http://")) Bookmark(url, title.ifBlank { url }) else null
  } }.distinctBy { it.url }
 } catch (_: Exception) { emptyList() }
 fun save(item: Bookmark) { write((all().filterNot { it.url == item.url } + item).takeLast(200)) }
 fun remove(url: String) { write(all().filterNot { it.url == url }) }
 private fun write(items: List<Bookmark>) { prefs.edit().putString("items", JSONArray(items.map { JSONObject().put("url", it.url).put("title", it.title) }).toString()).apply() }
}
