"""The offer and answer of `terrazzo.save_camera_picture`, reordered (camera_frame_sdp.py imports
nothing from HA)."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_camera_frame_sdp',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/camera_frame_sdp.py')
sdp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sdp)


def text(*lines):
    return '\r\n'.join(lines) + '\r\n'


OFFER = text(
    'v=0', 'a=group:BUNDLE 0 1',
    'm=video 9 UDP/TLS/RTP/SAVPF 96', 'a=ice-ufrag:u', 'a=ice-pwd:p', 'a=setup:actpass', 'a=mid:0', 'a=rtpmap:96 H264/90000',
    'm=audio 9 UDP/TLS/RTP/SAVPF 111', 'a=ice-ufrag:u', 'a=ice-pwd:p', 'a=setup:actpass', 'a=mid:1', 'a=rtpmap:111 opus/48000/2')
# As Google answers: numbered by position, candidates on the first section only.
ANSWER = text(
    'v=0', 'a=group:BUNDLE 0 1 2',
    'm=audio 9 UDP/TLS/RTP/SAVPF 111', 'a=candidate:1 1 udp 1 192.0.2.1 19305 typ host', 'a=ice-ufrag:g', 'a=ice-pwd:q', 'a=setup:passive', 'a=mid:0', 'a=sendrecv',
    'm=video 9 UDP/TLS/RTP/SAVPF 96', 'a=ice-ufrag:g', 'a=ice-pwd:q', 'a=setup:passive', 'a=mid:1', 'a=sendrecv',
    'm=application 9 DTLS/SCTP 5000', 'a=ice-ufrag:g', 'a=ice-pwd:q', 'a=setup:passive', 'a=mid:2')


def media(value):
    return [line for line in value.split('\r\n') if line.startswith(('m=', 'a=mid', 'a=group'))]


class CameraFrameSdpTest(unittest.TestCase):
    def test_an_offer_gets_googles_order_and_a_data_channel(self):
        offer = sdp.camera_offer(OFFER)
        self.assertEqual(media(offer), [
            'a=group:BUNDLE 1 0 2',
            'm=audio 9 UDP/TLS/RTP/SAVPF 111', 'a=mid:1',
            'm=video 9 UDP/TLS/RTP/SAVPF 96', 'a=mid:0',
            'm=application 9 UDP/DTLS/SCTP webrtc-datachannel', 'a=mid:2'])
        self.assertEqual(offer.count('a=ice-ufrag:u'), 3)

    def test_an_offer_already_in_order_is_left_alone(self):
        offer = sdp.camera_offer(OFFER)
        self.assertEqual(sdp.camera_offer(offer), offer)

    def test_the_answer_goes_back_in_the_offers_order_with_its_ids(self):
        answer = sdp.offerer_answer(OFFER, ANSWER)
        self.assertEqual(media(answer), [
            'a=group:BUNDLE 0 1',
            'm=video 9 UDP/TLS/RTP/SAVPF 96', 'a=mid:0',
            'm=audio 9 UDP/TLS/RTP/SAVPF 111', 'a=mid:1'])
        video = answer.split('m=audio')[0]
        self.assertIn('a=candidate:1', video)
        self.assertEqual(video.count('a=ice-ufrag'), 1)

    def test_what_cannot_be_matched_is_refused(self):
        with self.assertRaises(ValueError):
            sdp.camera_offer(text('v=0', 'm=video 9 x 96', 'a=mid:0'))
        with self.assertRaises(ValueError):
            sdp.offerer_answer(OFFER, 'offline')
        with self.assertRaises(ValueError):
            sdp.offerer_answer(OFFER, ANSWER.replace('m=video', 'm=text'))


if __name__ == '__main__':
    unittest.main()
