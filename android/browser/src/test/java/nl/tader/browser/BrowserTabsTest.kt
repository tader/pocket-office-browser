package nl.tader.browser

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import nl.tader.toolkit.EpocActivity
import nl.tader.toolkit.EpocApp
import nl.tader.toolkit.DockItem
import nl.tader.toolkit.DockStore
import nl.tader.toolkit.PinStore
import nl.tader.toolkit.Ui
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w600dp-h320dp-land-xhdpi")
class BrowserTabsTest {
 private fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
 @Test fun tabsKeepTheirOwnWebViewsAndClosingKeepsAnotherPage() {
  val activity = Robolectric.buildActivity(EpocActivity::class.java).setup().get(); Ui.init(activity)
  val workspace = BrowserWorkspace(activity); activity.setContentView(workspace)
  val address = all(workspace).filterIsInstance<EditText>().single()
  address.setText("https://one.example/"); address.onEditorAction(EditorInfo.IME_ACTION_GO)
  val first = all(workspace).filterIsInstance<WebView>().single()
  assertEquals("https://one.example/", Shadows.shadowOf(first).lastLoadedUrl)
  workspace.menuCommands().single { it.id == "browser.tab.new" }.action()
  address.setText("https://two.example/"); address.onEditorAction(EditorInfo.IME_ACTION_GO)
  val views = all(workspace).filterIsInstance<WebView>(); assertEquals(2, views.size)
  assertEquals("https://two.example/", Shadows.shadowOf(views[1]).lastLoadedUrl)
  address.requestFocus(); address.setText("unfinished query")
  workspace.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON))
  assertEquals(View.VISIBLE, views[0].visibility); assertEquals(View.GONE, views[1].visibility)
  views[1].webViewClient.onPageFinished(views[1], "https://two.example/new")
  assertNotEquals("https://two.example/new", address.text.toString())
  workspace.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, KeyEvent.META_CTRL_ON))
  assertEquals("unfinished query", address.text.toString())
  workspace.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON))
  workspace.menuCommands().single { it.id == "browser.tab.close" }.action()
  assertEquals(listOf(views[1]), all(workspace).filterIsInstance<WebView>())
  assertEquals("https://two.example/", Shadows.shadowOf(views[1]).lastLoadedUrl)
  workspace.menuCommands().single { it.id == "browser.tab.close" }.action()
  assertEquals(1, all(workspace).filterIsInstance<WebView>().size)
  activity.finish()
 }
 @Test fun openingPinnedBookmarkCreatesTabWithoutReplacingCurrentPage() {
  val activity = Robolectric.buildActivity(EpocActivity::class.java).setup().get(); Ui.init(activity)
  @Suppress("UNCHECKED_CAST") val apps = EpocActivity::class.java.getDeclaredField("apps").apply { isAccessible = true }.get(activity) as MutableList<EpocApp>
  val app = BrowserApp(); apps.add(app); activity.open(app)
  val pin = DockItem.bookmark("https://saved.example/", "Saved")!!
  activity.openItem(pin)
  val views = all(activity.window.decorView).filterIsInstance<WebView>()
  assertEquals(2, views.size); assertEquals("https://saved.example/", Shadows.shadowOf(views.last()).lastLoadedUrl)
  activity.finish()
 }
 @Test fun bookmarkCommandsPinTheChosenPageIndependently() {
  val activity = Robolectric.buildActivity(EpocActivity::class.java).setup().get(); Ui.init(activity)
  activity.getSharedPreferences("app-dock", 0).edit().clear().commit()
  activity.getSharedPreferences("system-pins", 0).edit().clear().commit()
  val bookmarks = BrowserBookmarks(activity)
  val saved = Bookmark("https://bookmark.example/page", "Bookmark fixture")
  bookmarks.save(saved)
  try {
   val workspace = BrowserWorkspace(activity); activity.setContentView(workspace)
   fun choose(command: String) {
    workspace.menuCommands().single { it.id == command }.action()
    val list = ShadowAlertDialog.getLatestAlertDialog().listView
    val position = (0 until list.count).single { list.getItemAtPosition(it).toString() == saved.title }
    list.performItemClick(list.getChildAt(position), position, list.getItemIdAtPosition(position))
   }
   choose("browser.bookmark.system")
   assertEquals(saved.url, PinStore(activity).items().single { it.kind == "bookmark" }.target)
   assertTrue(DockStore(activity).items().none { it.kind == "bookmark" })
   choose("browser.bookmark.dock")
   assertEquals(saved.url, DockStore(activity).items().single { it.kind == "bookmark" }.target)
   assertEquals(saved.url, PinStore(activity).items().single { it.kind == "bookmark" }.target)
  } finally {
   bookmarks.remove(saved.url)
   activity.getSharedPreferences("app-dock", 0).edit().clear().commit()
   activity.getSharedPreferences("system-pins", 0).edit().clear().commit()
   activity.finish()
  }
 }
 @Test fun browserBarsCanBeHiddenIndependentlyAndAddressShortcutRestoresNavigation() {
  val activity = Robolectric.buildActivity(EpocActivity::class.java).setup().get(); Ui.init(activity)
  val prefs = activity.getSharedPreferences("browser-view", 0); prefs.edit().clear().commit()
  try {
   val workspace = BrowserWorkspace(activity); activity.setContentView(workspace)
   fun command(id:String)=workspace.menuCommands().single { it.id == id }
   val tabs = command("browser.tabs.visible"); val nav = command("browser.navigation.visible")
   assertTrue(tabs.checkedNow!!()); assertTrue(nav.checkedNow!!())
   tabs.action(); assertFalse(tabs.checkedNow!!()); assertTrue(nav.checkedNow!!())
   nav.action(); assertFalse(nav.checkedNow!!())
   val restored=BrowserWorkspace(activity); activity.setContentView(restored)
   assertFalse(restored.menuCommands().single { it.id == "browser.tabs.visible" }.checkedNow!!())
   assertFalse(restored.menuCommands().single { it.id == "browser.navigation.visible" }.checkedNow!!())
   restored.menuCommands().single { it.id == "browser.address" }.action()
   assertTrue(restored.menuCommands().single { it.id == "browser.navigation.visible" }.checkedNow!!())
   assertTrue(all(restored).filterIsInstance<EditText>().single().hasFocus())
  } finally { prefs.edit().clear().commit(); activity.finish() }
 }
}
