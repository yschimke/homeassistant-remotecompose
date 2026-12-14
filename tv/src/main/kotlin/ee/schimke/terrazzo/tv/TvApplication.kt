package ee.schimke.terrazzo.tv

import android.app.Application
import ee.schimke.ha.rc.CardMemory

/**
 * The TV app renders cards through `rc-converter`, so its process-wide card caches (encoded
 * documents, design and launcher templates, icon vectors) give memory back on the same trim and
 * over-budget signals as the phone and the watch ([CardMemory]).
 */
class TvApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    CardMemory.install(this)
  }
}
