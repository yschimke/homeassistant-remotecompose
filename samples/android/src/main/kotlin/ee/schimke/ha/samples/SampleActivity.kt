package ee.schimke.ha.samples

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** The whole of each app: which sample it is comes from its manifest. */
class SampleActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val info = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
    val sample = sample(checkNotNull(info.metaData.getString("ee.schimke.ha.samples.ID")))
    setContent { SampleScreen(sample) }
  }
}
