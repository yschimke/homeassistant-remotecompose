package ee.schimke.ha.rc

import android.content.ComponentCallbacks2
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The card caches give memory back when the system asks, keeping the most recent while hidden. */
val CardMemoryTest by testSuite {
  robolectricTestSuite<CardMemoryTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class CardMemoryTestContent :
  RobolectricTestSuiteContent({
    test("trim to size keeps the most recently used") {
      val cache = InMemoryCardDocumentCache(maxEntries = 8)
      repeat(8) { cache.put(it, document(it)) }
      // Touch the oldest, so it is among the most recent.
      assertNotNull(cache.get(0))

      cache.trimToSize(3)

      assertNotNull(cache.get(0))
      assertNotNull(cache.get(7))
      assertNotNull(cache.get(6))
      assertNull(cache.get(5))
      assertNull(cache.get(1))
    }

    test("ui hidden shrinks the document cache and background empties it") {
      defaultCardDocumentCache.clear()
      val count = CardMemory.HIDDEN_DOCUMENTS + 10
      repeat(count) { defaultCardDocumentCache.put("card-$it", document(it)) }

      assertFalse(CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
      val kept = (0 until count).count { defaultCardDocumentCache.get("card-$it") != null }
      assertEquals(CardMemory.HIDDEN_DOCUMENTS, kept)
      assertNotNull(defaultCardDocumentCache.get("card-${count - 1}"))

      assertTrue(CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
      assertTrue((0 until count).none { defaultCardDocumentCache.get("card-$it") != null })
    }

    test("running low shrinks document cache and running critical empties it") {
      defaultCardDocumentCache.clear()
      val count = CardMemory.HIDDEN_DOCUMENTS + 10
      repeat(count) { defaultCardDocumentCache.put("run-$it", document(it)) }

      assertFalse(CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
      assertEquals(count, (0 until count).count { defaultCardDocumentCache.get("run-$it") != null })

      assertFalse(CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
      val kept = (0 until count).count { defaultCardDocumentCache.get("run-$it") != null }
      assertEquals(CardMemory.HIDDEN_DOCUMENTS, kept)

      assertTrue(CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
      assertTrue((0 until count).none { defaultCardDocumentCache.get("run-$it") != null })
    }

    test("a trim reports how many of the previous trims documents came back") {
      val cache = InMemoryCardDocumentCache(maxEntries = 16)
      repeat(10) { cache.put(it, document(it)) }

      val first = cache.trim(4)
      assertEquals(
        DocumentCacheTrim(sizeBefore = 10, kept = 4, previousDropped = 0, previousReRequested = 0),
        first,
      )
      assertEquals(6, first.dropped)

      // Back in view: two dropped documents asked for again (one twice), one never cached.
      cache.get(0)
      cache.get(0)
      cache.get(1)
      cache.get(99)
      cache.get(9) // kept: a hit

      val second = cache.trim(4)
      assertEquals(6, second.previousDropped)
      assertEquals(2, second.previousReRequested)
    }

    test("card memory reports document trims") {
      defaultCardDocumentCache.clear()
      val reports = mutableListOf<Triple<Int, Int, DocumentCacheTrim>>()
      CardMemory.onDocumentTrim = { level, previous, trim ->
        reports += Triple(level, previous, trim)
      }
      try {
        CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) // reset the previous trim
        reports.clear()
        repeat(CardMemory.HIDDEN_DOCUMENTS + 5) {
          defaultCardDocumentCache.put("r-$it", document(it))
        }

        CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        defaultCardDocumentCache.get("r-0")
        CardMemory.trim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)

        val (level, previous, trim) = reports.last()
        assertEquals(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, level)
        assertEquals(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, previous)
        assertEquals(5, trim.previousDropped)
        assertEquals(1, trim.previousReRequested)
        assertEquals(2, reports.size)
      } finally {
        CardMemory.onDocumentTrim = null
      }
    }

    test(
      "over budget backoff emits first immediately then backs off with window counts and resets",
    ) {
      val mb = 1024L * 1024L
      val backoff =
        OverBudgetBackoff(
          initialBackoffMs = 60_000L,
          maxBackoffMs = 240_000L,
          resetAfterMs = 600_000L,
        )

      // First hit emits immediately with count=1 and windowSeconds=0.
      val first = backoff.onHit(nowMs = 1_000L, usageBytes = 130 * mb, budgetBytes = 128 * mb)
      assertEquals(
        listOf(
          OverBudgetReport(
            scope = BudgetScope.Process,
            count = 1,
            usageBytes = 130 * mb,
            peakUsageBytes = 130 * mb,
            budgetBytes = 128 * mb,
            windowSeconds = 0L,
          ),
        ),
        first,
      )
      assertEquals(0L, backoff.flushDelayMs(1_000L))

      // Hits inside the 60s window are suppressed and counted with peak usage tracked.
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 11_000L, usageBytes = 140 * mb, budgetBytes = 128 * mb),
      )
      assertEquals(50_000L, backoff.flushDelayMs(11_000L))
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 25_000L, usageBytes = 155 * mb, budgetBytes = 128 * mb),
      )
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 40_000L, usageBytes = 135 * mb, budgetBytes = 128 * mb),
      )

      // Window expiry flushes the 3 accumulated hits and doubles backoff to 120s.
      val flushed = backoff.flush(nowMs = 61_000L)
      assertEquals(
        OverBudgetReport(
          scope = BudgetScope.Process,
          count = 3,
          usageBytes = 135 * mb,
          peakUsageBytes = 155 * mb,
          budgetBytes = 128 * mb,
          windowSeconds = 60L,
        ),
        flushed,
      )
      assertNull(backoff.flush(nowMs = 61_000L))

      // Next hit within the doubled 120s window is suppressed until t = 181_000L.
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 101_000L, usageBytes = 142 * mb, budgetBytes = 128 * mb),
      )
      assertEquals(80_000L, backoff.flushDelayMs(101_000L))

      // A hit after the 120s window emits pending + current and doubles backoff to 240s (cap).
      val nextWindow =
        backoff.onHit(nowMs = 181_000L, usageBytes = 150 * mb, budgetBytes = 128 * mb)
      assertEquals(
        listOf(
          OverBudgetReport(
            scope = BudgetScope.Process,
            count = 2,
            usageBytes = 150 * mb,
            peakUsageBytes = 150 * mb,
            budgetBytes = 128 * mb,
            windowSeconds = 120L,
          ),
        ),
        nextWindow,
      )

      // Backoff caps at maxBackoffMs (240s).
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 200_000L, usageBytes = 145 * mb, budgetBytes = 128 * mb),
      )
      assertNotNull(backoff.flush(nowMs = 421_000L))
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 422_000L, usageBytes = 145 * mb, budgetBytes = 128 * mb),
      )
      assertEquals(239_000L, backoff.flushDelayMs(422_000L))
      assertNotNull(backoff.flush(nowMs = 661_000L))

      // After >= 10 minutes of quiet (lastHitMs = 422_000L), next hit starts a fresh burst (60s).
      val fresh = backoff.onHit(nowMs = 1_100_000L, usageBytes = 132 * mb, budgetBytes = 128 * mb)
      assertEquals(1, fresh.size)
      assertEquals(1, fresh.single().count)
      assertEquals(0L, fresh.single().windowSeconds)
      assertEquals(
        emptyList(),
        backoff.onHit(nowMs = 1_110_000L, usageBytes = 134 * mb, budgetBytes = 128 * mb),
      )
      assertEquals(50_000L, backoff.flushDelayMs(1_110_000L))
    }

    test("over budget backoff resets after quiet even with pending hits in long window") {
      val mb = 1024L * 1024L
      val backoff =
        OverBudgetBackoff(
          initialBackoffMs = 60_000L,
          maxBackoffMs = 1_800_000L,
          resetAfterMs = 600_000L,
        )

      // Grow backoff past the 600s quiet threshold: 60s -> 120s -> 240s -> 480s -> 960s.
      var now = 0L
      assertEquals(1, backoff.onHit(now, 130 * mb, 128 * mb).size)
      for (windowMs in listOf(60_000L, 120_000L, 240_000L, 480_000L)) {
        now += windowMs
        assertEquals(1, backoff.onHit(now, 130 * mb, 128 * mb).size)
      }

      // One hit inside the 960s window remains pending.
      val emitAt = now
      assertEquals(emptyList(), backoff.onHit(emitAt + 5_000L, 150 * mb, 128 * mb))
      assertEquals(955_000L, backoff.flushDelayMs(emitAt + 5_000L))

      // After >= 600s of quiet (still inside the 960s window), a renewed burst flushes the pending
      // hit from the previous window AND immediately reports the new burst with a fresh 60s
      // backoff.
      val renewedAt = emitAt + 610_000L
      val reports = backoff.onHit(renewedAt, 135 * mb, 128 * mb)
      assertEquals(
        listOf(
          OverBudgetReport(
            scope = BudgetScope.Process,
            count = 1,
            usageBytes = 150 * mb,
            peakUsageBytes = 150 * mb,
            budgetBytes = 128 * mb,
            windowSeconds = 610L,
          ),
          OverBudgetReport(
            scope = BudgetScope.Process,
            count = 1,
            usageBytes = 135 * mb,
            peakUsageBytes = 135 * mb,
            budgetBytes = 128 * mb,
            windowSeconds = 0L,
          ),
        ),
        reports,
      )

      // Follow-up hit uses the reset 60s backoff window rather than 960s/1800s.
      assertEquals(emptyList(), backoff.onHit(renewedAt + 10_000L, 140 * mb, 128 * mb))
      assertEquals(50_000L, backoff.flushDelayMs(renewedAt + 10_000L))
    }

    test("over budget reports carry their budget scope") {
      val mb = 1024L * 1024L
      val backoff = OverBudgetBackoff(BudgetScope.Package)

      val first = backoff.onHit(nowMs = 0L, usageBytes = 100 * mb, budgetBytes = 200 * mb).single()
      assertEquals(BudgetScope.Package, first.scope)
      assertEquals("package", first.scope.key)
      assertTrue(
        backoff.onHit(nowMs = 1_000L, usageBytes = 110 * mb, budgetBytes = 200 * mb).isEmpty(),
      )
      assertEquals(BudgetScope.Package, backoff.flush(nowMs = 61_000L)?.scope)
    }

    test("over budget release runs at most once per interval") {
      val gate = OverBudgetReleaseGate(minIntervalMs = 30_000L)

      // The first callback releases; the once-a-second repeats that follow while still over budget
      // don't, until the interval has passed.
      assertTrue(gate.tryRelease(nowMs = 5_000L))
      for (t in 6_000L until 35_000L step 1_000L) assertFalse(gate.tryRelease(t), "t=$t")
      assertTrue(gate.tryRelease(nowMs = 35_000L))
      assertFalse(gate.tryRelease(nowMs = 36_000L))
      assertTrue(gate.tryRelease(nowMs = 200_000L))
    }
  })

private fun document(i: Int) = CardDocument(ByteArray(1) { i.toByte() }, i, i)
