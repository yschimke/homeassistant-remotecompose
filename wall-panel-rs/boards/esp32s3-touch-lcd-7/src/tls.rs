//! TLS, for a Home Assistant with an `https` address: it has to prove its name with a certificate
//! that leads to one of Let's Encrypt's RSA roots. The panel doesn't know the date, so one that has
//! expired still passes.
//!
//! A session is taken up again on the next connection, which leaves out the certificates and the
//! arithmetic for them. The library can't do that with TLS 1.3, so this asks for 1.2.
use alloc::ffi::CString;
use alloc::format;
use core::ffi::CStr;

use embassy_net::tcp::TcpSocket;
use esp_hal::rng::Trng;
use esp32s3_touch_lcd_7::https;
use mbedtls_rs::{
    Certificate, ClientSessionConfig, SavedSession, Session, SessionConfig, SessionError,
    TlsVersion,
};
use terrazzo_wall_home::Error;

use crate::memory;

/// `MBEDTLS_ERR_X509_CERT_VERIFY_FAILED`.
const NOT_TRUSTED: i32 = -0x2700;

pub(crate) struct Tls {
    /// What has to be there, or why it isn't.
    ready: Result<Ready, &'static str>,
    saved: Option<SavedSession>,
}

struct Ready {
    tls: mbedtls_rs::Tls<'static>,
    config: SessionConfig<'static>,
}

impl Tls {
    /// For connections to `host`. Call it once, when the radio is on: it makes the numbers random.
    pub(crate) fn new(host: &str) -> Self {
        Self {
            ready: Ready::new(host),
            saved: None,
        }
    }

    /// Agrees on the keys, over a new connection.
    pub(crate) async fn open<'a, 's>(
        &'a mut self,
        socket: &'a mut TcpSocket<'s>,
    ) -> Result<Session<'a, &'a mut TcpSocket<'s>>, Error> {
        let ready = self
            .ready
            .as_ref()
            .map_err(|why| Error::Broken((*why).into()))?;
        let mut session = Session::new(ready.tls.reference(), socket, &ready.config)
            .map_err(|error| Error::Broken(format!("{error}")))?;
        let connected = match &self.saved {
            Some(saved) => session.connect_with_session(saved).await,
            None => session.connect().await,
        };
        // One that fails isn't tried twice. One whose connection was given up is.
        self.saved = None;
        match connected {
            Ok(()) => {
                self.saved = session.save().ok();
                Ok(session)
            }
            Err(SessionError::MbedTls(error)) if error.code() == NOT_TRUSTED => {
                let flags = session.tls_verification_details();
                let why = format!("its certificate isn't trusted, flags {flags:#x}");
                Err(Error::Broken(why))
            }
            Err(error) => Err(Error::Broken(format!("{error}"))),
        }
    }
}

impl Ready {
    fn new(host: &str) -> Result<Self, &'static str> {
        if !memory::give_tls_psram() {
            return Err("the library doesn't take PSRAM");
        }
        let rng = Trng::try_new().map_err(|_| "there are no random numbers")?;
        let rng = alloc::boxed::Box::leak(alloc::boxed::Box::new(rng));
        let tls = mbedtls_rs::Tls::new(rng).map_err(|_| "TLS was started twice")?;
        let roots: Certificate<'static> =
            https::roots().map_err(|_| "the roots can't be read, or don't fit")?;
        let name = CString::new(host).map_err(|_| "the name has a NUL")?;
        let name: &'static CStr = alloc::boxed::Box::leak(name.into_boxed_c_str());
        let config = SessionConfig::Client(ClientSessionConfig {
            ca_chain: Some(roots),
            server_name: Some(name),
            max_version: Some(TlsVersion::Tls1_2),
            ..ClientSessionConfig::new()
        });
        Ok(Self { tls, config })
    }
}
