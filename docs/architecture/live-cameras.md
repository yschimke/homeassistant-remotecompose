# Live cameras

How the phone app shows a camera's live view.

| Where | WebRTC camera | Any other camera |
| --- | --- | --- |
| The sheet a camera (or an entity paired with one) opens | Video at its own rate, no sound | Home Assistant's MJPEG stream, else a still a second |
| A dashboard card with `camera_view: live`, or one turned live from its long-press sheet | Its video's latest picture, every 2 s | A still every 2 s once turned live, else every 5 s |
| Any other dashboard card | A still every 5 s | A still every 5 s |
| A home-screen widget of a card with `camera_view: live` | One frame of its video, with the time it was taken | A still, each time the widget is drawn |

## WebRTC

Some cameras only stream over WebRTC. For Google's Nest cameras Home Assistant's still picture and
MJPEG stream are a placeholder, so without WebRTC they are a black rectangle.

- `CameraWebRtc` (`ha-client`) carries the offer and answer over the app's WebSocket
  (`camera/webrtc/…`). The video then flows between the phone and the camera, or go2rtc for a camera
  Home Assistant plays through it. Home Assistant keeps a Nest stream extended while the offer's
  subscription lasts, and stops it when that ends.
- `WebRtcPlayer` (`app/…/video`) plays one into a sink, on Google's library as built by
  [webrtc-sdk](https://github.com/webrtc-sdk/android). It adds about 12 MB of native code per ABI
  (6 MB compressed), and is loaded on the first stream.
- `LiveVideos` holds one connection per camera for the session, shared by the card and the sheet,
  and drops it 5 s after nothing shows it. A camera that fails is tried again after 30 s, with the
  MJPEG stream standing in on the sheet meanwhile.
- A dashboard card is a Remote Compose document, which names a picture and has nowhere to put a
  video. So `VideoPictures` keeps a playing camera's latest frame, and the image stack serves it in
  place of the camera's still. It is forgotten after 10 s, so a stopped video never passes for now.

## Home-screen widgets

A launcher can't play video, so a widget shows one frame, sampled from the video
(`WidgetCameraFrames`) while a session follows the widgets' states:

- when the app connects, and as a widget's entities visibly change while it is open;
- when a state wake ([live widget updates](live-widget-updates.md)) opens a background window for a
  widget with **Live updates** on: the cameras of the widgets whose entities changed;
- when a `picture-entity` card's picture is tapped (`WidgetFrameWorker`), in place of opening the
  camera's details. The widget says "updating…" meanwhile. A card whose `tap_action` is anything
  but more-info keeps it.

Except for a tap, a camera is asked at most once a minute. It has 15 s to show a frame. The widget
is drawn with its new states first and again with the frame. `CameraFrames` keeps the frame, out of backups, until
the next one or sign-out, so the redraws in between, the routine 30-minute one included, show it
again and never connect to the camera. The time it was taken follows the card's name ("Back door ·
09:17"); a card that hides its name shows no time.

![A back door widget: a flat test frame, then "Back door · 9:26 AM" and "Person · 1 min ago"](images/widget-live-camera.png)

## Limits

- Dashboard cards move every 2 s; the sheet is the full-rate view.
- `camera_view: auto`, Lovelace's default, stays a still, as on the web. A Nest camera's card needs
  `camera_view: live`.
- A camera's widget is woken by the card's other entities (a motion sensor, a status), as a
  camera's own state seldom changes. FCM may hold that wake while the phone dozes, so the frame can
  miss what set it off.
- The watch, the TV and the car still show stills, so a Nest camera is a placeholder there.
- No sound, and no talking back.
