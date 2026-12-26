package ee.schimke.terrazzo.wasmo

/** An `application/x-www-form-urlencoded` body. Everything but unreserved characters is escaped. */
internal fun form(values: Map<String, String>): String =
  values.entries.joinToString("&") { (name, value) -> "${escape(name)}=${escape(value)}" }

private fun escape(text: String) = buildString {
  for (byte in text.encodeToByteArray()) {
    val char = byte.toInt().toChar()
    if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char in "-._~") append(char)
    else append('%').append(byte.toHexString(HexFormat.UpperCase))
  }
}
