package ee.schimke.terrazzo.tv.signin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/**
 * [text] as a QR code: black on white with its quiet zone, whatever the theme, so phones read it.
 */
@Composable
fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
  val code = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
  Canvas(
    modifier
      .semantics { contentDescription = description }
      .background(Color.White, RoundedCornerShape(16.dp))
      .padding(20.dp),
  ) {
    // Whole pixels, so no seams show between the modules.
    val cell = (size.minDimension / code.width).toInt().toFloat()
    val left = (size.width - cell * code.width) / 2
    val top = (size.height - cell * code.height) / 2
    for (y in 0 until code.height) for (x in 0 until code.width) if (code[x, y].toInt() == 1)
      drawRect(Color.Black, Offset(left + x * cell, top + y * cell), Size(cell, cell))
  }
}
