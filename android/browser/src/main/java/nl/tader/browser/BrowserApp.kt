package nl.tader.browser

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import nl.tader.toolkit.*

class BrowserApp : EpocApp, EpocTargetApp {
 override val name = "Browser"
 private var workspace: BrowserWorkspace? = null
 private var pending: String? = null
 override fun create(host: EpocHost): View {
  val browser = BrowserWorkspace(host); workspace = browser
  pending?.let { browser.openTarget(it); pending = null }
  host.commands(emptyList())
  return host.shell(name, browser, browser.railCommands(), browser)
 }
 override fun openTarget(target: String) { workspace?.openTarget(target) ?: run { pending = target } }
}

/** An address can be a web URL, a host, or a search. Never execute typed schemes. */
internal fun browserDestination(input: String): String? {
 val text = input.trim()
 if (text.isEmpty()) return null
 val hostWithPort = Regex("^(?:localhost|[A-Za-z0-9.-]+\\.[A-Za-z]{2,}|\\[[0-9A-Fa-f:]+\\]):[0-9]+(?:[/?#].*)?$").matches(text)
 val scheme = if (hostWithPort) null else Regex("^[A-Za-z][A-Za-z0-9+.-]*:").find(text)?.value?.dropLast(1)?.lowercase()
 if (scheme != null && scheme !in setOf("http", "https")) return null
 if (scheme != null) {
  val uri = Uri.parse(text)
  return text.takeIf { uri.host != null && uri.userInfo == null }
 }
 val isHost = !text.any(Char::isWhitespace) && (text.substringBefore('/').substringBefore(':').contains('.') || text.startsWith("localhost") || text.startsWith("["))
 if (!isHost) return "https://duckduckgo.com/?q=${Uri.encode(text)}"
 val candidate = "https://$text"; val uri = Uri.parse(candidate)
 return candidate.takeIf { uri.host != null && uri.userInfo == null }
}

internal class BrowserWorkspace(private val host: EpocHost) : LinearLayout(host.activity), EpocCommandProvider, EpocStatusProvider {
 private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
 private fun label(en: String, nl: String) = UiStyle.label(en, nl)
 private val address = EditText(context).apply {
  setSingleLine(true); textSize = 15f; hint = label("Search or enter address", "Zoek of voer een adres in")
  contentDescription = label("Address or search", "Adres of zoekopdracht")
  inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
  imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI; UiStyle.bindText(this)
  setOnEditorActionListener { _, action, event ->
   if (action == EditorInfo.IME_ACTION_GO || event?.let { it.keyCode == KeyEvent.KEYCODE_ENTER && it.action == KeyEvent.ACTION_DOWN } == true) { navigate(); true } else false
  }
 }
 private val notice = TextView(context).apply { textSize = 12f; setPadding(dp(8), dp(5), dp(8), dp(5)); visibility = GONE; UiStyle.bindText(this) }
 private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = GONE }
 private val start = LinearLayout(context).apply {
  orientation = VERTICAL; gravity = android.view.Gravity.CENTER; setPadding(dp(24), dp(16), dp(24), dp(16)); UiStyle.bindSurface(this)
  addView(TextView(context).apply { text = label("Web", "Web"); textSize = 27f; setTypeface(null, android.graphics.Typeface.BOLD); gravity = android.view.Gravity.CENTER; UiStyle.bindText(this) })
  addView(TextView(context).apply { text = label("Press Ctrl+L to enter an address or search.", "Druk op Ctrl+L voor een adres of zoekopdracht."); textSize = 15f; gravity = android.view.Gravity.CENTER; setPadding(0, dp(8), 0, 0); UiStyle.bindText(this) })
  addView(TextView(context).apply { text = "Ctrl+L  ·  Alt+← / Alt+→  ·  Ctrl+R"; textSize = 12f; gravity = android.view.Gravity.CENTER; setPadding(0, dp(16), 0, 0); UiStyle.bindText(this) })
 }
 private var pageTitle = ""
 private var loading = false
 private var swallowTabUp = false
 private val viewPrefs = context.getSharedPreferences("browser-view", 0)
 private val bookmarks = BrowserBookmarks(context)
 private data class Tab(val view: WebView, var title: String = "", var loading: Boolean = false, var progress: Int = 0, var notice: String = "", var draft: String = "")
 private val tabs = mutableListOf<Tab>()
 private var activeIndex = 0
 private val active: Tab get() = tabs[activeIndex]
 private val web: WebView get() = active.view
 private val tabStrip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
 private val tabScroll = android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabStrip) }
 private val body = android.widget.FrameLayout(context)
 private fun tabFor(view: WebView) = tabs.firstOrNull { it.view === view }
 private fun isActive(tab: Tab) = tabs.getOrNull(activeIndex) === tab
 private fun newWebView(): WebView = WebView(context).apply {
  visibility = GONE
  settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.setSupportMultipleWindows(true)
  settings.allowFileAccess = false; settings.allowContentAccess = false
  settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
  setDownloadListener { url, userAgent, disposition, mime, _ -> download(url, userAgent, disposition, mime) }
  webChromeClient = object : WebChromeClient() {
   override fun onProgressChanged(view: WebView, value: Int) { val tab = tabFor(view) ?: return; tab.progress = value; if (isActive(tab)) { this@BrowserWorkspace.progress.progress = value; this@BrowserWorkspace.progress.visibility = if (value in 1..99) VISIBLE else GONE } }
   override fun onReceivedTitle(view: WebView, title: String?) { val tab = tabFor(view) ?: return; tab.title = title.orEmpty(); if (isActive(tab)) pageTitle = tab.title; renderTabs() }
   override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
    if (!isUserGesture || tabFor(view) == null) return false
    createTab(focus = false); (resultMsg.obj as WebView.WebViewTransport).webView = web; resultMsg.sendToTarget(); return true
   }
   override fun onShowFileChooser(view: WebView, callback: android.webkit.ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean = BrowserFilePicker.open(host.activity, callback, params)
  }
  webViewClient = object : WebViewClient() {
   override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
    val uri = request.url
    if (uri.scheme?.lowercase() in setOf("http", "https")) return false
    if (request.isForMainFrame && request.hasGesture() && uri.scheme?.lowercase() in setOf("mailto", "tel", "geo")) {
     try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: ActivityNotFoundException) { showNotice(label("No app can open this link.", "Geen app kan deze link openen.")) }
    }
    return true
   }
   override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
    val tab = tabFor(view) ?: return; tab.loading = true; tab.notice = if (url?.startsWith("http://", ignoreCase = true) == true) label("Not secure · HTTP connection", "Niet beveiligd · HTTP-verbinding") else ""
    if (isActive(tab)) { loading = true; showTabNotice(tab); start.visibility = GONE; view.visibility = VISIBLE; if (!address.hasFocus()) address.setText(url.orEmpty()); refreshControls() }; renderTabs()
   }
   override fun onPageFinished(view: WebView, url: String?) { val tab = tabFor(view) ?: return; tab.loading = false; if (isActive(tab)) { loading = false; if (!address.hasFocus()) address.setText(url.orEmpty()); refreshControls() }; renderTabs() }
   override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
    if (request.isForMainFrame) { val tab = tabFor(view) ?: return; tab.loading = false; tab.notice = label("Page could not be loaded. Check the address or connection, then retry.", "Pagina kon niet worden geladen. Controleer het adres of de verbinding en probeer opnieuw."); if (isActive(tab)) { loading = false; showTabNotice(tab); refreshControls() }; renderTabs() }
   }
  }
 }
 private fun command(label: String, id: String, key: Int = 0, shortcut: String? = null, enabled: (() -> Boolean)? = null, action: () -> Unit) =
  EpocCommand(label, id = id, group = "Pagina", shortcutKey = key, shortcutLabel = shortcut, enabledNow = enabled, action = action)
 private val back = command("Terug", "browser.back", shortcut = "Alt+←", enabled = { web.canGoBack() }) { web.goBack() }
 private val forward = command("Vooruit", "browser.forward", shortcut = "Alt+→", enabled = { web.canGoForward() }) { web.goForward() }
 private val reload = command("Vernieuwen", "browser.reload", KeyEvent.KEYCODE_R, "Ctrl+R", enabled = { web.url != null }) { web.reload() }
 private val stop = command("Stoppen", "browser.stop", enabled = { loading }) { web.stopLoading(); active.loading = false; loading = false; progress.visibility = GONE; refreshControls(); renderTabs() }
 private val location = command("Adres", "browser.address", KeyEvent.KEYCODE_L, "Ctrl+L") { focusAddress() }
 private val newTab = command("Nieuwe tab", "browser.tab.new", KeyEvent.KEYCODE_N, "Ctrl+N") { createTab() }
 private val closeTab = command("Tab sluiten", "browser.tab.close", KeyEvent.KEYCODE_W, "Ctrl+W") { closeCurrentTab() }
 private val bookmark = command("Bladwijzer toevoegen", "browser.bookmark.add", KeyEvent.KEYCODE_D, "Ctrl+D", enabled = { web.url?.startsWith("http") == true }) {
  val url = web.url ?: return@command; bookmarks.save(Bookmark(url, pageTitle.ifBlank { url }))
 }
 private val openBookmarks = command("Bladwijzers", "browser.bookmark.open", KeyEvent.KEYCODE_B, "Ctrl+B") { chooseBookmark(false) }
 private val removeBookmark = command("Bladwijzer verwijderen", "browser.bookmark.remove", enabled = { bookmarks.all().isNotEmpty() }) { chooseBookmark(true) }
 private val pinSystem = command("Bladwijzer op System plaatsen", "browser.bookmark.system", enabled = { bookmarks.all().isNotEmpty() }) { chooseBookmarkPin(false) }
 private val pinDock = command("Bladwijzer op app-balk plaatsen", "browser.bookmark.dock", enabled = { bookmarks.all().isNotEmpty() }) { chooseBookmarkPin(true) }
 private val downloads = command("Downloads", "browser.downloads") {
  try { context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
  catch (_: ActivityNotFoundException) { showNotice(label("Downloads are not available on this device.", "Downloads zijn niet beschikbaar op dit apparaat.")) }
 }
 private val tabsVisible = EpocCommand("Tabbalk tonen", id = "browser.tabs.visible", group = "Beeld", menuPath = listOf("Werkbalken"), checkedNow = { tabsRow.visibility == VISIBLE }) {
  val show = tabsRow.visibility != VISIBLE; viewPrefs.edit().putBoolean("tabs", show).apply(); tabsRow.visibility = if (show) VISIBLE else GONE
  if (!show && tabStrip.hasFocus()) web.requestFocus()
 }
 private val navigationVisible = EpocCommand("Navigatiebalk tonen", id = "browser.navigation.visible", group = "Beeld", menuPath = listOf("Werkbalken"), checkedNow = { toolbar.visibility == VISIBLE }) {
  val show = toolbar.visibility != VISIBLE; viewPrefs.edit().putBoolean("navigation", show).apply(); toolbar.visibility = if (show) VISIBLE else GONE
  if (!show && address.hasFocus()) { address.clearFocus(); if (web.url == null) { isFocusableInTouchMode = true; requestFocus() } else web.requestFocus() }
 }
 // The suite lifts marked toolbars into non-focusable chrome; an address field must stay in the workspace.
 private val toolbar = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; UiStyle.watch(this, "browser-toolbar") { setBackgroundColor(UiStyle.current().surface) } }
 private val tabsRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; UiStyle.watch(this, "browser-tabs") { setBackgroundColor(UiStyle.current().surface) } }
 init {
  orientation = VERTICAL; UiStyle.bindSurface(this)
  tabs.add(Tab(newWebView()))
  tabsRow.visibility = if (viewPrefs.getBoolean("tabs", true)) VISIBLE else GONE
  toolbar.visibility = if (viewPrefs.getBoolean("navigation", true)) VISIBLE else GONE
  tabsRow.addView(tabScroll, LayoutParams(0, dp(36), 1f))
  tabsRow.addView(NativeToolbar.selector(context, newTab) { "+" }, LayoutParams(dp(40), dp(36)))
  tabsRow.addView(NativeToolbar.selector(context, closeTab) { "×" }, LayoutParams(dp(40), dp(36)))
  addView(tabsRow, LayoutParams(-1, dp(36)))
  toolbar.addView(NativeToolbar.selector(context, back) { "←" }, LayoutParams(dp(42), -1))
  toolbar.addView(NativeToolbar.selector(context, forward) { "→" }, LayoutParams(dp(42), -1))
  toolbar.addView(address, LayoutParams(0, -1, 1f))
  toolbar.addView(NativeToolbar.selector(context, reload) { "↻" }, LayoutParams(dp(42), -1))
  addView(toolbar, LayoutParams(-1, dp(42))); addView(progress, LayoutParams(-1, dp(3))); addView(notice, LayoutParams(-1, -2))
  body.addView(start); body.addView(web); addView(body, LayoutParams(-1, 0, 1f))
  UiStyle.watch(notice, "browser-notice") { notice.setBackgroundColor(UiStyle.current().surface) }
  renderTabs()
 }
 override fun onAttachedToWindow() { super.onAttachedToWindow(); if (web.url == null && toolbar.visibility == VISIBLE) post { focusAddress() } }
 private fun focusAddress() { if (toolbar.visibility != VISIBLE) { toolbar.visibility = VISIBLE; viewPrefs.edit().putBoolean("navigation", true).apply() }; address.requestFocus(); address.selectAll() }
 private fun createTab(url: String? = null, focus: Boolean = true) {
  saveDraft(); val tab = Tab(newWebView()); tabs.add(tab); body.addView(tab.view); selectTab(tabs.lastIndex, save = false, focusContent = focus)
  if (url != null) openUrl(url) else if (focus) focusAddress()
 }
 private fun saveDraft() { if (address.hasFocus() && tabs.isNotEmpty()) active.draft = address.text.toString() }
 private fun selectTab(index: Int, save: Boolean = true, focusContent: Boolean = true) {
  if (index !in tabs.indices) return
  val wasEditing = address.hasFocus(); if (save) saveDraft(); activeIndex = index
  tabs.forEachIndexed { i, tab -> tab.view.visibility = if (i == index && tab.view.url != null) VISIBLE else GONE }
  start.visibility = if (active.view.url == null) VISIBLE else GONE
  pageTitle = active.title; loading = active.loading; progress.progress = active.progress; progress.visibility = if (active.progress in 1..99 && active.loading) VISIBLE else GONE
  address.setText(active.draft.ifBlank { active.view.url.orEmpty() }); address.setSelection(address.length()); showTabNotice(active); renderTabs(); refreshControls()
  if (focusContent && !wasEditing) { if (active.view.url == null) focusAddress() else active.view.requestFocus() }
 }
 private fun closeCurrentTab() {
  val old = tabs.removeAt(activeIndex); body.removeView(old.view); old.view.stopLoading(); old.view.destroy()
  if (tabs.isEmpty()) { tabs.add(Tab(newWebView())); body.addView(tabs[0].view) }
  activeIndex = activeIndex.coerceAtMost(tabs.lastIndex); selectTab(activeIndex, save = false)
 }
 private fun renderTabs() {
  val focused = tabStrip.indexOfChild(tabStrip.findFocus())
  tabStrip.removeAllViews()
  tabs.forEachIndexed { index, tab ->
   val caption = tab.title.ifBlank { tab.view.url?.let { Uri.parse(it).host }.orEmpty().ifBlank { label("New tab", "Nieuwe tab") } }
   val button = android.widget.Button(context).apply {
    text = (if (tab.loading) "◦ " else "") + caption; contentDescription = label("Tab", "Tab") + " ${index + 1}: $caption" + if (index == activeIndex) label(", selected", ", geselecteerd") else ""
    isAllCaps = false; textSize = 12f; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; minWidth = 0; minimumWidth = 0
    UiStyle.watch(this, "tab-colour") {
     val t = UiStyle.current(); setTextColor(if (index == activeIndex) t.selectionInk else t.ink)
     fun shape(focused: Boolean) = android.graphics.drawable.GradientDrawable().apply { setColor(if (index == activeIndex) t.selection else t.surface); if (focused) setStroke(dp(2), t.ink) else setStroke(dp(1), t.border) }
     background = android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), shape(true)); addState(intArrayOf(android.R.attr.state_pressed), shape(true)); addState(intArrayOf(), shape(false)) }
    }
    setOnClickListener { selectTab(index); if (active.view.url == null) focusAddress() else active.view.requestFocus() }
   }
   tabStrip.addView(button, LayoutParams(dp(145), dp(36)))
  }
  if (focused in tabs.indices) tabStrip.getChildAt(focused)?.requestFocus()
  tabStrip.getChildAt(activeIndex)?.let { child -> tabScroll.post { tabScroll.smoothScrollTo((child.left - dp(12)).coerceAtLeast(0), 0) } }
 }
 private fun showTabNotice(tab: Tab) { notice.text = tab.notice; notice.visibility = if (tab.notice.isBlank()) GONE else VISIBLE }
 fun openTarget(url: String) { if (browserDestination(url) == url && Uri.parse(url).scheme?.lowercase() in setOf("http", "https")) createTab(url) }
 private fun openUrl(destination: String) {
  active.draft = ""; address.setText(destination)
  start.visibility = GONE; web.visibility = VISIBLE
  (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
  address.clearFocus(); web.requestFocus(); web.loadUrl(destination)
 }
 private fun navigate() {
  val destination = browserDestination(address.text.toString())
  if (destination == null) { showNotice(label("Enter a web address or search.", "Voer een webadres of zoekopdracht in.")); return }
  openUrl(destination)
 }
 private fun showNotice(text: String) { active.notice = text; showTabNotice(active) }
 private fun download(url: String, userAgent: String?, disposition: String?, mime: String?) {
  val uri = Uri.parse(url)
  if (uri.scheme?.lowercase() !in setOf("http", "https")) { showNotice(label("This download cannot be opened.", "Deze download kan niet worden geopend.")); return }
  try {
   val filename = android.webkit.URLUtil.guessFileName(url, disposition, mime).replace(Regex("[/\\\\\\p{Cntrl}]"), "_").take(180).ifBlank { "download" }
   val request = android.app.DownloadManager.Request(uri).setTitle(filename)
    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
    .setDestinationInExternalFilesDir(context, android.os.Environment.DIRECTORY_DOWNLOADS, "${java.util.UUID.randomUUID()}/$filename")
   if (!mime.isNullOrBlank()) request.setMimeType(mime)
   if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
   android.webkit.CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let { request.addRequestHeader("Cookie", it) }
   context.getSystemService(android.app.DownloadManager::class.java).enqueue(request)
  } catch (_: Exception) { showNotice(label("Download could not be started.", "Download kon niet worden gestart.")) }
 }
 private fun chooseBookmark(remove: Boolean) {
  val items = bookmarks.all()
  if (items.isEmpty()) { showNotice(label("No bookmarks yet. Use Ctrl+D to save this page.", "Nog geen bladwijzers. Bewaar deze pagina met Ctrl+D.")); return }
  EpocDialogBuilder(context).titleUi(if (remove) "Bladwijzer verwijderen" else "Bladwijzers")
   .setItems(items.map { it.title }.toTypedArray()) { _, index ->
    val item = items[index]
    if (remove) bookmarks.remove(item.url) else { address.setText(item.url); navigate() }
   }.negativeUi("Annuleren", null).showUi()
 }
 private fun chooseBookmarkPin(dock: Boolean) {
  val items = bookmarks.all(); if (items.isEmpty()) return
  EpocDialogBuilder(context).titleUi(if (dock) "Bladwijzer op app-balk plaatsen" else "Bladwijzer op System plaatsen")
   .setItems(items.map { it.title }.toTypedArray()) { _, index ->
    val item = items[index]; val pin = DockItem.bookmark(item.url, item.title)
    if (pin == null) showNotice(label("This address cannot be pinned.", "Dit adres kan niet worden vastgezet."))
    else if (dock) host.pinToDock(pin) else PinStore(context).add(pin)
   }.negativeUi("Annuleren", null).showUi()
 }
 private fun refreshControls() { NativeToolbar.refresh(toolbar); generateSequence(parent) { it.parent }.filterIsInstance<EpocShell>().firstOrNull()?.update() }
 fun railCommands() = listOf(location, back, forward, reload, stop)
 override fun menuOrder()=AppMenus.order("Browser")
 override fun menuCommands() = railCommands() + listOf(newTab, closeTab, bookmark, openBookmarks, removeBookmark, pinSystem, pinDock, downloads, tabsVisible, navigationVisible)
 override fun statusText(): CharSequence = pageTitle.ifBlank { label("Web browser", "Webbrowser") }
 override fun dispatchKeyEvent(event: KeyEvent): Boolean {
  if (event.action == KeyEvent.ACTION_DOWN && event.isAltPressed && event.repeatCount == 0) {
   if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && web.canGoBack()) { web.goBack(); return true }
   if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && web.canGoForward()) { web.goForward(); return true }
  }
  if (event.keyCode == KeyEvent.KEYCODE_TAB && event.action == KeyEvent.ACTION_DOWN && event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
   if (event.repeatCount == 0) selectTab((activeIndex + (if (event.isShiftPressed) -1 else 1) + tabs.size) % tabs.size)
   swallowTabUp = true; return true
  }
  if (event.keyCode == KeyEvent.KEYCODE_TAB && event.action == KeyEvent.ACTION_UP && swallowTabUp) { swallowTabUp = false; return true }
  return super.dispatchKeyEvent(event)
 }
}
