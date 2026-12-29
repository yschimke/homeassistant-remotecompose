# Camera pictures

`terrazzo.save_camera_picture` takes one picture of a camera and saves it to a file. It is for the
"last person seen" picture on a dashboard, saved by an automation when a sensor says so.

Home Assistant's `camera.snapshot` already does this for most cameras, and for those the action
takes the same still. A camera that only streams over WebRTC, as Google's Nest cameras do, gives
`camera.snapshot` a placeholder. When someone watches one, Home Assistant passes the connection's
offer and answer along, and the video goes straight to the browser: nothing on the server sees it.

## How one is taken

Home Assistant runs its own go2rtc, which can watch WebRTC and make a JPEG, but has no Nest support.
`camera_frame.py` introduces the two:

1. It serves a one-time address on the loopback and gives it to go2rtc as a source.
2. go2rtc posts an offer there. The camera's entity answers it, as it would a browser's.
3. go2rtc connects to the camera and returns a still.
4. The source is removed, the camera's stream is ended and the address is gone.

Nothing is connected between pictures, and nothing needs installing.

Google wants audio, video and a data channel in that order; go2rtc offers video, then audio. The two
descriptions are matched by position, so `camera_frame_sdp.py` reorders the offer, and the answer
back. Google numbers its sections by position and puts its addresses on the first one only.

## Limits

- It needs Home Assistant's `go2rtc` integration, which `default_config` sets up. One configured with
  a `url` on another machine can't reach the loopback address, so it can't be used.
- The picture is the stream's first. A Nest camera starts at 640 by 360.
- The picture is from when the action runs, which is when the camera's event reaches Home Assistant,
  not from the event itself.
- A picture that fails leaves the last one in place, and the action fails with the reason.

## Tests

`camera_frame_sdp_test.py` covers the reordering. `installed-camera-picture.test.mjs` runs the action
in a real Home Assistant with its own go2rtc and a test camera that is as strict as Google's.
