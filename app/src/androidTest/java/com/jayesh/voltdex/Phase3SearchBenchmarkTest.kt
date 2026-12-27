package com.jayesh.voltdex

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jayesh.voltdex.data.local.VoltDexDatabase
import com.jayesh.voltdex.data.repository.ProductRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase3SearchBenchmarkTest {

    @Test
    fun benchmarksDatabaseSearchLatencyIndependentlyOfImages() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VoltDexDatabase::class.java).build()
        try {
            val repo = ProductRepository(db)
            repo.ensureSeeded()

            val queries = listOf(
                "6a switch",
                "switch 6 amp",
                "anchor white switch",
                "16a socket",
                "2.5 mm wire",
                "havells mcb"
            )

            // Warm-up query
            repo.searchPaged("switch")

            val report = StringBuilder("Phase 3 DB Search Latency Benchmark (10,000 products, paged 40):\n")
            queries.forEach { q ->
                val result = repo.searchPaged(q)
                report.appendLine("  '$q' -> total=${result.totalCount}, returned=${result.products.size}, dbLatency=${result.executionTimeMs}ms")
                assertTrue("Expected latency < 100ms for '$q' but was ${result.executionTimeMs}ms", result.executionTimeMs < 100L)
            }
            Log.i("VoltDexBenchmark", report.toString())
        } finally {
            db.close()
        }
    }
}
