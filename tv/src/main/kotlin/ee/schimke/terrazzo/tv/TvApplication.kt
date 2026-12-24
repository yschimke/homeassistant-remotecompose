package ee.schimke.terrazzo.tv

import android.app.Application
import ee.schimke.ha.rc.CardMemory
import ee.schimke.terrazzo.tv.home.TvHome

/**
 * The TV app renders cards through `rc-converter`, so its process-wide card caches (encoded
 * documents, design and launcher templates, icon vectors) give memory back on the same trim and
 * over-budget signals as the phone and the watch ([CardMemory]).
 */
class TvApplication : Application() {
  val graph by lazy { TvGraph(this) }
  val home by lazy { TvHome(graph) }

  override fun onCreate() {
    super.onCreate()
    CardMemory.install(this)
  }
}
