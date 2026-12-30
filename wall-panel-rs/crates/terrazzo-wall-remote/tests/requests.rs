//! What requests are taken, and what each is read as.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]
use terrazzo_wall_remote::{Call, HEAD_BYTES, Key, Refusal, Status, bmp, read};

const KEY: &str = "0123456789abcdef0123456789abcdef";
const HASH: &str = "00ff000000000000000000000000000000000000000000000000000000000001";

fn ask(line: &str, headers: &str, has_taps: bool) -> Result<Option<Call>, Refusal> {
    let head = format!("{line} HTTP/1.1\r\nHost: panel\r\n{headers}\r\n");
    let read = read(head.as_bytes(), Key::new(KEY).unwrap(), has_taps)?;
    Ok(read.map(|(call, bytes)| {
        assert_eq!(bytes, head.len());
        call
    }))
}

fn with_key(line: &str) -> Result<Option<Call>, Refusal> {
    ask(line, &format!("x-panel-key: {KEY}\r\n"), true)
}

#[test]
fn each_call_is_read() {
    let calls = [
        ("GET /status", Call::Status),
        ("GET /log", Call::Log),
        ("GET /snapshot.bmp", Call::Snapshot { packed: false }),
        ("GET /snapshot.runs", Call::Snapshot { packed: true }),
        ("POST /bench", Call::Bench),
        ("POST /page?by=1", Call::Page { forward: true }),
        ("POST /page?by=-1", Call::Page { forward: false }),
        (
            "POST /dashboard?path=wall%2Dpanel%20%C3%A9",
            Call::Dashboard("wall-panel é".into()),
        ),
        ("POST /tap?x=799&y=0", Call::Tap { x: 799, y: 0 }),
        ("POST /restart", Call::Restart { safe: false }),
        ("POST /restart?safe=1", Call::Restart { safe: true }),
    ];
    for (line, call) in calls {
        assert_eq!(with_key(line), Ok(Some(call)), "{line}");
    }
}

#[test]
fn an_update_says_its_length_and_hash() {
    let headers = format!("X-Panel-Key: {KEY}\r\nContent-Length: 1199024\r\n");
    let mut sha256 = [0; 32];
    (sha256[1], sha256[31]) = (0xFF, 1);
    for (rest, rehearse) in [("", false), ("&rehearse=1", true)] {
        let line = format!("POST /update?sha256={HASH}{rest}");
        let update = Call::Update {
            length: 1_199_024,
            unpacked: None,
            sha256,
            rehearse,
        };
        assert_eq!(ask(&line, &headers, false), Ok(Some(update)));
        let packed = ask(&format!("{line}&unpacked=1500000"), &headers, false);
        assert!(matches!(
            packed,
            Ok(Some(Call::Update {
                unpacked: Some(1_500_000),
                ..
            }))
        ));
        let nonsense = ask(&format!("{line}&unpacked=x"), &headers, false);
        assert_eq!(nonsense, Err(Refusal::Malformed));
        assert_eq!(with_key(&line), Err(Refusal::Malformed), "no length");
    }
    for hash in [
        "",
        "00",
        &HASH[1..],
        &HASH.replace("ff", "+f"),
        &HASH.replace("ff", "é"),
    ] {
        let line = format!("POST /update?sha256={hash}");
        assert_eq!(
            ask(&line, &headers, false),
            Err(Refusal::Malformed),
            "{hash}"
        );
    }
}

#[test]
fn nothing_is_said_without_the_key() {
    let long = format!("X-Panel-Key: {KEY}0\r\n");
    let short = format!("X-Panel-Key: {}\r\n", &KEY[1..]);
    let other = format!("X-Panel-Key: {}\r\n", KEY.replace('f', "e"));
    let upper = format!("X-Panel-Key: {}\r\n", KEY.to_uppercase());
    let twice = format!("X-Panel-Key: {KEY}\r\nX-Panel-Key: {KEY}\r\n");
    let bearer = format!("Authorization: Bearer {KEY}\r\n");
    for headers in [
        "",
        "X-Panel-Key:\r\n",
        &long,
        &short,
        &other,
        &upper,
        &twice,
        &bearer,
    ] {
        for line in ["GET /status", "GET /nothing", "POST /restart", "POST /page"] {
            assert_eq!(
                ask(line, headers, true),
                Err(Refusal::Unauthorized),
                "{headers}"
            );
        }
    }
    for garbage in ["\0\0\0\0\r\n\r\n", "GET\r\n\r\n", "\u{16}\u{3}\u{1}hello"] {
        let read = read(garbage.as_bytes(), Key::new(KEY).unwrap(), true);
        assert_eq!(read, Err(Refusal::Unauthorized));
    }
    assert!(Key::new(&KEY[1..]).is_none());
    assert!(Key::new("").is_none());
}

#[test]
fn a_panel_with_a_real_home_behind_it_has_no_taps() {
    let headers = format!("X-Panel-Key: {KEY}\r\n");
    for line in ["POST /tap?x=1&y=1", "POST /tap", "GET /tap?x=1&y=1"] {
        assert_eq!(ask(line, &headers, false), Err(Refusal::NotFound));
    }
}

#[test]
fn what_makes_no_sense_is_refused() {
    let malformed = [
        "POST /page",
        "POST /page?by=2",
        "POST /dashboard",
        "POST /dashboard?path=",
        "POST /dashboard?path=%zz",
        "POST /dashboard?path=%f",
        "POST /dashboard?path=%ff",
        "POST /tap?x=1",
        "POST /tap?x=-1&y=1",
        "POST /tap?x=70000&y=1",
    ];
    for line in malformed {
        assert_eq!(with_key(line), Err(Refusal::Malformed), "{line}");
    }
    // A link or a picture in a page can only GET.
    for line in [
        "GET /",
        "GET /restart",
        "GET /page?by=1",
        "POST /status",
        "PUT /update",
    ] {
        assert_eq!(with_key(line), Err(Refusal::NotFound), "{line}");
    }
}

#[test]
fn a_head_comes_in_pieces_and_ends() {
    let head = format!("GET /status HTTP/1.1\r\nX-Panel-Key: {KEY}\r\n\r\nbody");
    let key = Key::new(KEY).unwrap();
    let end = head.len() - 4;
    for count in 0..end {
        assert_eq!(read(&head.as_bytes()[..count], key, true), Ok(None));
    }
    assert_eq!(
        read(head.as_bytes(), key, true),
        Ok(Some((Call::Status, end)))
    );
    let endless = format!("GET /{}", "a".repeat(HEAD_BYTES));
    assert_eq!(
        read(endless.as_bytes(), key, true),
        Err(Refusal::Unauthorized)
    );
}

#[test]
fn a_snapshot_is_a_bmp() {
    let header = bmp::header(800, 480);
    let word = |at: usize| u32::from_le_bytes(header[at..at + 4].try_into().unwrap());
    assert_eq!(&header[..2], b"BM");
    assert_eq!(word(2), 66 + 800 * 480 * 2);
    assert_eq!(bmp::length(800, 480), Some(word(2)));
    assert_eq!((word(10), word(14)), (66, 40));
    assert_eq!((word(18), word(22) as i32), (800, -480));
    // One plane, 16 bits, with masks.
    assert_eq!((word(26), word(30)), (1 | 16 << 16, 3));
    assert_eq!([word(54), word(58), word(62)], [0xF800, 0x07E0, 0x001F]);
}

#[test]
fn the_status_is_json() {
    let status = Status {
        mode: "safe",
        last_stop: "panicked at \"ui.rs\"".into(),
        ..Status::default()
    };
    let json: serde_json::Value = serde_json::from_str(&status.to_json()).unwrap();
    assert_eq!(json["mode"], "safe");
    assert_eq!(json["last_stop"], "panicked at \"ui.rs\"");
    assert!(json["memory"]["psram_largest"].is_null());
}
