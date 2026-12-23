package ee.schimke.ha.rc

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** The font scale a widget captured in this host is drawn at. */
internal val CaptureHost.captureFontScale: Float
  get() = resources.configuration.fontScale

/** A card's picture, decoded no larger than a card draws it; null when it isn't an image. */
internal fun decodeCardImage(bytes: ByteArray): ImageBitmap? =
  decodeBoundedBitmap(bytes)?.asImageBitmap()
