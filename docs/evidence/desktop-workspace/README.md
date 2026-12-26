# Terrazzo desktop workspace evidence

These images come from the running Linux X11 JVM app. All dashboards, entities, readings and
credentials are synthetic; no real Home Assistant instance was used. The `before-` images are
release 1.10.0 with the same made-up home.

- `01-overview.png` (`before-overview.png`): the sidebar and a dashboard in the default card style.
- `02-details.png` (`before-card-click.png`): what clicking a card shows.
- `03-settings.png` (`before-settings.png`): Settings.
- `04-dark.png`: the same dashboard while the system prefers dark.
- `05-smallest-window.png`: the 800-wide window.

The home in the pictures has more devices than `demo-server.py` below, which is enough to open the
app and try it.

## Reproduce the fixture

The app's sign-in requires HTTPS. Generate a temporary localhost certificate and add it to a
copy of the JDK truststore for this test process; production connection rules are unchanged.
The generated certificate, private key and truststore are not committed.

```sh
mkdir -p /tmp/terrazzo-demo-tls
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=localhost \
  -addext subjectAltName=DNS:localhost,IP:127.0.0.1 \
  -keyout /tmp/terrazzo-demo-tls/key.pem -out /tmp/terrazzo-demo-tls/cert.pem
cp "$JAVA_HOME/lib/security/cacerts" /tmp/terrazzo-demo-tls/truststore
keytool -importcert -noprompt -alias terrazzo-desktop-demo \
  -file /tmp/terrazzo-demo-tls/cert.pem \
  -keystore /tmp/terrazzo-demo-tls/truststore -storepass changeit
python3 -m venv /tmp/terrazzo-demo-venv
/tmp/terrazzo-demo-venv/bin/pip install websockets==16.0
/tmp/terrazzo-demo-venv/bin/python docs/evidence/desktop-workspace/demo-server.py \
  --cert /tmp/terrazzo-demo-tls/cert.pem --key /tmp/terrazzo-demo-tls/key.pem
```

In a second terminal, create `/tmp/terrazzo-demo.init.gradle`:

```groovy
allprojects {
    tasks.withType(JavaExec).configureEach {
        systemProperty 'user.home', '/tmp/terrazzo-desktop-smoke'
        systemProperty 'javax.net.ssl.trustStore', '/tmp/terrazzo-demo-tls/truststore'
        systemProperty 'javax.net.ssl.trustStorePassword', 'changeit'
    }
}
```

Run `./gradlew -I /tmp/terrazzo-demo.init.gradle :app-ui:run`, open **Advanced options**, and connect to
`https://localhost:18124` with the fixture token `desktop-demo-token`.
The fixture accepts reads and subscriptions; dashboard writes are unsupported.

macOS menu/Dock behavior, Wayland, and real Home Assistant installations still need
platform/integration verification.
