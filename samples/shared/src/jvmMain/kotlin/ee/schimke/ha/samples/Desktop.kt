package ee.schimke.ha.samples

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.singleWindowApplication

/** `runSample -Psample=<id>`: one sample in a window. */
fun main(args: Array<String>) {
  val sample = sample(args.firstOrNull() ?: Wled.app.id)
  singleWindowApplication(WindowState(size = DpSize(900.dp, 760.dp)), title = sample.app.name) {
    SampleScreen(sample)
  }
}
