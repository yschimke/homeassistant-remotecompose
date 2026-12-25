package ee.schimke.ha.rc

/**
 * The Remote Compose operations of the app's capture profile, `androidXExperimentalWrap`
 * (AndroidX's experimental platform profile), which a capture without Android names itself:
 * `LibraryCaptureProfileTest` checks they are still the profile's.
 */
val APP_CAPTURE_OPERATIONS: Set<Int> =
  (listOf(0, 2, 14, 16, 58, 59, 60, 63, 64, 66, 67, 80, 81, 83, 93, 95, 96, 120) +
      (38..49) +
      (51..56) +
      (100..118) +
      (121..131) +
      (133..161) +
      (163..194) +
      (196..250))
    .toSet()
