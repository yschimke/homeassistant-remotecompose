# Desktop workspace

Run `./gradlew :app-ui:run` to open the JVM app on macOS, Linux, or Windows.

## The window

The sidebar names the home and says whether it is connected, then lists its dashboards with the
icons Home Assistant gives them, and Settings. It is the only place to switch dashboards. While
editing a dashboard or an agent draft, the sidebar and the navigation shortcuts are disabled; finish
or cancel the edit through its existing controls before switching away.

Clicking a card opens that device's details over the dashboard: its state, its controls, the last
day, and its attributes folded away. **Find a device** opens the same details for any device in the
home, by name or room, whether or not a dashboard shows it.

In a section, a tile takes half the width and other cards all of it, unless the card's
`grid_options` say otherwise, as in Home Assistant.

The app ships Inter, for its own screens and for cards that name no font. Cards start in the Home
Assistant style; a style chosen in Settings is kept. Light and dark follow the system, which on
Linux means asking the desktop portal.

## Shortcuts

| Action | Linux and Windows | macOS |
| --- | --- | --- |
| Find a device | Ctrl+K or Ctrl+F | Command+K |
| Home (the first dashboard) | Ctrl+1 | Command+1 |
| Edit dashboard | Ctrl+E | Command+E |
| Settings | Ctrl+, | Command+, |
| Full screen | F11 | Control+Command+F |
| Quit | Ctrl+Q | Command+Q |

macOS has them in its menu bar. Linux and Windows have no menu bar; Settings lists them there.

On macOS, closing the window hides it while keeping the app running. Clicking the Dock icon
reopens it; Quit stops the app. Linux and Windows close the app when its window closes.
The desktop window starts at 1200×850 with an 800×600 minimum.

The shortcuts, the sidebar and Find a device are the JVM host's alone. Browser, panel and Android
hosts keep their existing navigation; the browser shares the details, Settings and section widths. Native macOS menu/Dock behavior and Wayland need platform
verification; Linux X11 screenshots and reproduction details accompany the PR.

The app also draws a dashboard from files without opening a window: see
[Dashboard previews](dashboard-preview.md).
