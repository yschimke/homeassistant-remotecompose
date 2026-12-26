@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import platform.posix.memcpy

@Composable
actual fun rememberHomePlatform(app: HomeApp): HomePlatform =
  remember(app) {
    HomePlatform(
      WebSessionBrowser(),
      KeychainSecretStore("ee.schimke.ha.embed.${app.id}"),
      CachesStorage("home-assistant-embed-${app.id}"),
    )
  }

/** The system's sign-in sheet. It catches the redirect itself, so no URL type is declared. */
internal class WebSessionBrowser : SignInBrowser {
  private val anchor = Anchor()

  override suspend fun authorize(url: String, redirectUri: String): String? =
    withContext(Dispatchers.Main) {
      suspendCancellableCoroutine { waiting ->
        val session =
          ASWebAuthenticationSession(
            uRL = NSURL(string = url),
            callbackURLScheme = redirectUri.substringBefore(':'),
          ) { answer, error ->
            if (!waiting.isActive) return@ASWebAuthenticationSession
            when {
              answer != null -> waiting.resume(answer.absoluteString)
              error?.code == ASWebAuthenticationSessionErrorCodeCanceledLogin ->
                waiting.resume(null)
              else ->
                waiting.resumeWithException(
                  SignInException(error?.localizedDescription ?: "The sign-in page didn't open."),
                )
            }
          }
        session.presentationContextProvider = anchor
        waiting.invokeOnCancellation { session.cancel() }
        session.start()
      }
    }

  private class Anchor : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(
      session: ASWebAuthenticationSession,
    ): ASPresentationAnchor = UIApplication.sharedApplication.keyWindow ?: UIWindow()
  }
}

/** The keychain, for this device alone. */
internal class KeychainSecretStore(private val service: String) : SecretStore {
  override suspend fun read(name: String): String? = memScoped {
    val found = alloc<CFTypeRefVar>()
    val status =
      withItem(name) { query ->
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        SecItemCopyMatching(query, found.ptr)
      }
    if (status != errSecSuccess) return null
    val data = CFBridgingRelease(found.value) as? NSData ?: return null
    NSString.create(data, NSUTF8StringEncoding) as String?
  }

  override suspend fun write(name: String, value: String?) {
    withItem(name) { SecItemDelete(it) }
    if (value == null) return
    @Suppress("CAST_NEVER_SUCCEEDS")
    val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: return
    val status =
      withItem(name) { item ->
        item.put(kSecValueData, data)
        CFDictionarySetValue(
          item,
          kSecAttrAccessible,
          kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        )
        SecItemAdd(item, null)
      }
    if (status != errSecSuccess) throw SignInException("The keychain refused (error $status).")
  }

  private inline fun <T> withItem(name: String, block: (CFMutableDictionaryRef) -> T): T {
    val item =
      CFDictionaryCreateMutable(
        null,
        0,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
      )!!
    try {
      CFDictionarySetValue(item, kSecClass, kSecClassGenericPassword)
      item.put(kSecAttrService, service)
      item.put(kSecAttrAccount, name)
      return block(item)
    } finally {
      CFRelease(item)
    }
  }

  /** The dictionary keeps its own hold on [value], so ours goes at once. */
  private fun CFMutableDictionaryRef.put(key: platform.CoreFoundation.CFStringRef?, value: Any) {
    val held = CFBridgingRetain(value)
    CFDictionarySetValue(this, key, held)
    CFRelease(held)
  }
}

/** Files in the caches directory, which the system may empty when space is short. */
internal class CachesStorage(private val directory: String) : HomeStorage {
  private val path =
    NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first()
      as String + "/" + directory

  override suspend fun read(name: String): ByteArray? =
    withContext(Dispatchers.Default) {
      NSData.dataWithContentsOfFile("$path/$name")?.let { data ->
        ByteArray(data.length.toInt()).also { bytes ->
          if (bytes.isNotEmpty()) {
            bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
          }
        }
      }
    }

  override suspend fun write(name: String, bytes: ByteArray) {
    withContext(Dispatchers.Default) {
      NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
      val data =
        if (bytes.isEmpty()) NSData()
        else
          bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
      data.writeToFile("$path/$name", atomically = true)
    }
  }
}
