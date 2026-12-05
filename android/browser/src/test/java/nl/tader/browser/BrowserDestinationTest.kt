package nl.tader.browser

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class BrowserDestinationTest {
 @Test fun addressesAndSearches() {
  assertEquals("https://example.org/path", browserDestination(" example.org/path "))
  assertEquals("http://example.org/", browserDestination("http://example.org/"))
  assertEquals("https://example.org:8080/path", browserDestination("example.org:8080/path"))
  assertEquals("https://localhost:8080/", browserDestination("localhost:8080/"))
  assertEquals("https://duckduckgo.com/?q=two%20words", browserDestination("two words"))
  assertNull(browserDestination(""))
 }
 @Test fun typedExecutableAndCredentialSchemesAreRejected() {
  assertNull(browserDestination("javascript:alert(1)"))
  assertNull(browserDestination("file:///data/private"))
  assertNull(browserDestination("https://user:password@example.org/"))
  assertNull(browserDestination("user@example.org"))
 }
}
