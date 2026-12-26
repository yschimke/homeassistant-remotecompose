package ee.schimke.terrazzo.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import ee.schimke.ha.design.CachedFontFace
import ee.schimke.ha.design.Sha256
import ee.schimke.terrazzo.desktop.preview.PREVIEW_COMMAND
import ee.schimke.terrazzo.desktop.preview.runDashboardPreview
import ee.schimke.terrazzo.shared.DesktopAgentGrants
import ee.schimke.terrazzo.shared.DesktopCommands
import ee.schimke.terrazzo.shared.DesktopShortcuts
import ee.schimke.terrazzo.shared.DesktopStyle
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.desktop.AppReopenedListener

/** The X11 WM_CLASS, matched by `StartupWMClass` in the Linux packages' `terrazzo.desktop`. */
private const val WM_CLASS = "terrazzo"

fun main(args: Array<String>) {
  // Draws a dashboard draft to pictures and exits: no app window, account or Home Assistant.
  if (args.firstOrNull() == PREVIEW_COMMAND) runDashboardPreview(args.drop(1))
  val isMac = System.getProperty("os.name").contains("Mac")
  if (isMac) {
    System.setProperty("apple.laf.useScreenMenuBar", "true")
    System.setProperty("apple.awt.application.name", "Terrazzo")
  }
  nameX11WindowClass()
  Runtime.getRuntime().addShutdownHook(Thread { dev.datlag.kcef.KCEF.disposeBlocking() })
  // A connected agent and running sessions survive closing the app.
  DesktopAgentGrants.use()
  val icon =
    BitmapPainter(
      checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream("terrazzo.png"))
        .use(::loadImageBitmap),
    )
  application {
    val commands = remember { DesktopCommands() }
    val state = rememberWindowState(width = 1200.dp, height = 850.dp)
    var visible by remember { mutableStateOf(true) }
    var beforeFullscreen by remember { mutableStateOf(WindowPlacement.Floating) }
    var beforeFullscreenSize by remember { mutableStateOf(state.size) }
    var beforeFullscreenPosition by remember { mutableStateOf(state.position) }
    fun toggleFullscreen() {
      if (state.placement == WindowPlacement.Fullscreen) {
        state.placement = beforeFullscreen
        state.size = beforeFullscreenSize
        state.position = beforeFullscreenPosition
      } else {
        beforeFullscreen = state.placement
        beforeFullscreenSize = state.size
        beforeFullscreenPosition = state.position
        state.placement = WindowPlacement.Fullscreen
      }
    }
    Window(
      onCloseRequest = { if (isMac) visible = false else exitApplication() },
      title = "Terrazzo",
      icon = icon,
      state = state,
      visible = visible,
      onPreviewKeyEvent = { event ->
        // macOS has these in its menu bar.
        when (if (isMac) null else windowCommand(event)) {
          null -> false
          WindowCommand.Home -> true.also { commands.home() }
          WindowCommand.Edit -> true.also { commands.edit() }
          WindowCommand.Find -> true.also { commands.find() }
          WindowCommand.Chat -> true.also { commands.chat() }
          WindowCommand.Settings -> true.also { commands.settings() }
          WindowCommand.FullScreen -> true.also { toggleFullscreen() }
          WindowCommand.Quit -> true.also { exitApplication() }
        }
      },
    ) {
      DisposableEffect(window) {
        window.minimumSize = Dimension(800, 600)
        val desktop = if (isMac && Desktop.isDesktopSupported()) Desktop.getDesktop() else null
        val reopen = AppReopenedListener {
          visible = true
          state.isMinimized = false
          window.toFront()
        }
        desktop?.addAppEventListener(reopen)
        if (desktop?.isSupported(Desktop.Action.APP_QUIT_HANDLER) == true) {
          desktop.setQuitHandler { _, response ->
            response.cancelQuit()
            exitApplication()
          }
        }
        onDispose {
          desktop?.removeAppEventListener(reopen)
          if (desktop?.isSupported(Desktop.Action.APP_QUIT_HANDLER) == true)
            desktop.setQuitHandler(null)
        }
      }
      if (isMac)
        MenuBar {
          Menu("Dashboard") {
            Item(
              "Home",
              enabled = commands.canNavigate,
              shortcut = KeyShortcut(Key.One, meta = true),
              onClick = commands::home,
            )
            Item(
              "Find a device",
              enabled = commands.canFind,
              shortcut = KeyShortcut(Key.K, meta = true),
              onClick = commands::find,
            )
            Item(
              "Chat with your home",
              enabled = commands.canChat,
              shortcut = KeyShortcut(Key.J, meta = true),
              onClick = commands::chat,
            )
            Item(
              "Edit dashboard",
              enabled = commands.canEdit,
              shortcut = KeyShortcut(Key.E, meta = true),
              onClick = commands::edit,
            )
            Separator()
            Item(
              "Settings",
              enabled = commands.canNavigate,
              shortcut = KeyShortcut(Key.Comma, meta = true),
              onClick = commands::settings,
            )
          }
          Menu("Window") {
            CheckboxItem(
              "Full Screen",
              checked = state.placement == WindowPlacement.Fullscreen,
              shortcut = KeyShortcut(Key.F, ctrl = true, meta = true),
              onCheckedChange = { toggleFullscreen() },
            )
            Item(
              "Minimize",
              shortcut = KeyShortcut(Key.M, meta = true),
              onClick = { state.isMinimized = true },
            )
          }
        }
      val dark = rememberSystemInDarkTheme()
      val style =
        remember(dark) { DesktopStyle(interFont, interFiles, dark, DesktopShortcuts(isMac)) }
      DesktopApp(
        desktopCommands = commands,
        isFullScreen = state.placement == WindowPlacement.Fullscreen,
        onToggleFullScreen = ::toggleFullscreen,
        style = style,
      )
    }
  }
}

/** What a key press asks of the window on Linux and Windows, which have no menu bar. */
internal enum class WindowCommand {
  Home,
  Edit,
  Find,
  Chat,
  Settings,
  FullScreen,
  Quit,
}

internal fun windowCommand(event: KeyEvent): WindowCommand? =
  if (event.type != KeyEventType.KeyDown) null
  else
    windowCommand(
      event.key,
      ctrl = event.isCtrlPressed,
      otherModifier = event.isAltPressed || event.isShiftPressed || event.isMetaPressed,
    )

internal fun windowCommand(key: Key, ctrl: Boolean, otherModifier: Boolean): WindowCommand? =
  when {
    otherModifier -> null
    !ctrl -> WindowCommand.FullScreen.takeIf { key == Key.F11 }
    else ->
      when (key) {
        Key.One -> WindowCommand.Home
        Key.E -> WindowCommand.Edit
        Key.K,
        Key.F -> WindowCommand.Find
        Key.J -> WindowCommand.Chat
        Key.Comma -> WindowCommand.Settings
        Key.Q -> WindowCommand.Quit
        else -> null
      }
  }

/** Inter, shipped with the app so it looks the same whatever fonts the system has. */
private val interFiles =
  listOf("Inter-Regular" to 400, "Inter-Medium" to 500, "Inter-SemiBold" to 600).map {
    (file, weight) ->
    val bytes =
      checkNotNull(
          Thread.currentThread().contextClassLoader.getResourceAsStream("fonts/$file.otf"),
        )
        .use { it.readBytes() }
    CachedFontFace("Inter", weight, italic = false, Sha256.hex(bytes), bytes)
  }

private val interFont =
  FontFamily(interFiles.map { Font("terrazzo-${it.sha256}", it.bytes, FontWeight(it.weight)) })

/**
 * AWT names every window's class after the main class (`ee-schimke-terrazzo-desktop-MainKt`), so
 * docks and taskbars can't match the window to its launcher. Must run before the first window.
 */
private fun nameX11WindowClass() {
  val toolkit = Toolkit.getDefaultToolkit()
  if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return
  toolkit.javaClass.getDeclaredField("awtAppClassName").apply {
    isAccessible = true
    set(toolkit, WM_CLASS)
  }
}
