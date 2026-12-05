package nl.tader.browser

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BrowserBookmarksTest {
 @Test fun bookmarkSurvivesReopenAndCanBeUpdatedAndRemoved() {
  val context = RuntimeEnvironment.getApplication(); context.getSharedPreferences("browser-bookmarks", 0).edit().clear().commit()
  val bookmarks = BrowserBookmarks(context)
  bookmarks.save(Bookmark("https://example.org/", "First"))
  bookmarks.save(Bookmark("https://example.org/", "Updated"))
  assertEquals(listOf(Bookmark("https://example.org/", "Updated")), BrowserBookmarks(context).all())
  bookmarks.remove("https://example.org/"); assertTrue(BrowserBookmarks(context).all().isEmpty())
 }
}
