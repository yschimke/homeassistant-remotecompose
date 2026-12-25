# Live cameras

How the phone app shows a camera's live view.

| Where | WebRTC camera | Any other camera |
| --- | --- | --- |
| The sheet a camera (or an entity paired with one) opens | Video at its own rate, no sound | Home Assistant's MJPEG stream, else a still a second |
| A dashboard card with `camera_view: live`, or one turned live from its long-press sheet | Its video's latest picture, every 2 s | A still every 2 s once turned live, else every 5 s |
| Any other dashboard card | A still every 5 s | A still every 5 s |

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

## Limits

- Dashboard cards move every 2 s; the sheet is the full-rate view.
- `camera_view: auto`, Lovelace's default, stays a still, as on the web. A Nest camera's card needs
  `camera_view: live`.
- Widgets, the watch, the TV and the car still show stills, so a Nest camera is a placeholder there.
- No sound, and no talking back.
