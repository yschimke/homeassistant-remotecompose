package ee.schimke.terrazzo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Throwaway: a loud banner over the whole app, to check PR builds on the simulator. */
@Composable
internal fun SimPrBanner(content: @Composable () -> Unit) {
  Box(Modifier.fillMaxSize()) {
    content()
    Text(
      text = "SIMULATOR PR TEST",
      color = Color.Yellow,
      fontSize = 22.sp,
      fontWeight = FontWeight.Black,
      textAlign = TextAlign.Center,
      modifier =
        Modifier.align(Alignment.TopCenter)
          .fillMaxWidth()
          .background(Color(0xFFFF00AA))
          .statusBarsPadding()
          .padding(vertical = 8.dp),
    )
  }
}
