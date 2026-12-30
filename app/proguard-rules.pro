# Rules for every minified build of the app, whichever crash reporter is
# compiled in (backend-specific rules live in crashlytics-rules.pro).

# Enums restored from saved state. `rememberSaveable { mutableStateOf(SomeEnum.X) }`
# parcels the enum as a Serializable, and restoring it (rotation, or process
# death while sign-in is in a Custom Tab) goes through Enum.valueOf, which on
# Android looks up the enum's static `values()` reflectively. The build doesn't
# apply the SDK's default proguard-android-optimize.txt, so nothing kept that
# method and R8 removed it: the restore threw NoSuchMethodException and took
# the app down (Crashlytics, LoginControllerKt.rememberKeyedLauncher). This is
# the same rule the default file carries.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# androidx.window references the OEM window-extension classes (androidx.window.extensions.** /
# androidx.window.sidecar.**), which the system provides at runtime and no build bundles: an R8
# "Missing classes" error wherever window is on the classpath. That used to be only the
# Crashlytics build (firebase-sessions), so these lived in crashlytics-rules.pro; window now comes
# in without it too, and the benchmark build failed R8 on exactly these classes.
-dontwarn androidx.window.extensions.WindowExtensions
-dontwarn androidx.window.extensions.WindowExtensionsProvider
-dontwarn androidx.window.extensions.area.ExtensionWindowAreaPresentation
-dontwarn androidx.window.extensions.core.util.function.Consumer
-dontwarn androidx.window.extensions.core.util.function.Function
-dontwarn androidx.window.extensions.core.util.function.Predicate
-dontwarn androidx.window.extensions.layout.DisplayFeature
-dontwarn androidx.window.extensions.layout.FoldingFeature
-dontwarn androidx.window.extensions.layout.WindowLayoutComponent
-dontwarn androidx.window.extensions.layout.WindowLayoutInfo
-dontwarn androidx.window.sidecar.SidecarDeviceState
-dontwarn androidx.window.sidecar.SidecarDisplayFeature
-dontwarn androidx.window.sidecar.SidecarInterface$SidecarCallback
-dontwarn androidx.window.sidecar.SidecarInterface
-dontwarn androidx.window.sidecar.SidecarProvider
-dontwarn androidx.window.sidecar.SidecarWindowLayoutInfo

# AppFunctions (assistant/): androidx.appfunctions links against the AppFunctions extension
# library that some devices provide at runtime (an optional <uses-library> in its own manifest),
# so it is never on the build classpath.
-dontwarn com.android.extensions.appfunctions.**

# Android XR (room/SpatialRoom.kt, room/SpatialPins.kt): androidx.xr.scenecore links against the
# XR system extensions (com.android.extensions.xr.**, and the older android.extensions.xr.**),
# which only an XR headset provides at runtime, so they are never on the build classpath. Without
# these R8 fails the release build with "Missing classes" — which skipped the Play upload for
# v0.1.73 through v0.1.75.
-dontwarn com.android.extensions.xr.**
-dontwarn android.extensions.xr.**

# Ktor's server (DemoHaServer, demo mode's loopback Home Assistant) asks whether an IntelliJ
# debugger is attached through java.lang.management, which Android doesn't have. It only checks
# for a debugger, so the missing classes are never reached.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

# WebRTC (video/): the native library calls into these classes by name, and the AAR ships no rules.
# org.jni_zero is its JNI glue: the library looks up JniZero as it loads and aborts the whole app
# without it, and no Kotlin or Java refers to it, so R8 would drop it.
# scripts/check-native-class-names.py checks a minified build for the next such class.
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
# JniZero refers to JniZeroJni, which the AAR leaves out, only in a method nothing calls.
-dontwarn org.jni_zero.**
-dontwarn org.webrtc.**

# Android XR's renderer (libimpress_api_jni) looks these up by name too, and its AAR's own rules
# miss them.
-keep class androidx.xr.scenecore.spatial.rendering.impress.AssetAnimator { *; }
-keep class androidx.xr.scenecore.spatial.rendering.impress.AssetLoader { *; }
