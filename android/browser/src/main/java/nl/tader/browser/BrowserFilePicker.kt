package nl.tader.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import java.lang.ref.WeakReference

/** One user-initiated picker at a time; no file URI is exposed to a page until chosen. */
object BrowserFilePicker {
 private const val REQUEST = 7193
 private var owner: WeakReference<Activity>? = null
 private var pending: ValueCallback<Array<Uri>>? = null
 @Suppress("DEPRECATION")
 fun open(activity: Activity, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
  pending?.onReceiveValue(null); pending = callback; owner = WeakReference(activity)
  return try { activity.startActivityForResult(params.createIntent(), REQUEST); true }
  catch (_: ActivityNotFoundException) { pending = null; owner = null; callback.onReceiveValue(null); true }
 }
 fun result(activity: Activity, request: Int, result: Int, data: Intent?): Boolean {
  if (request != REQUEST) return false
  val callback = pending; val sameOwner = owner?.get() === activity
  pending = null; owner = null
  callback?.onReceiveValue(if (sameOwner) WebChromeClient.FileChooserParams.parseResult(result, data) else null)
  return true
 }
 fun clear(activity: Activity) { if (owner?.get() === activity) { pending?.onReceiveValue(null); pending = null; owner = null } }
}
